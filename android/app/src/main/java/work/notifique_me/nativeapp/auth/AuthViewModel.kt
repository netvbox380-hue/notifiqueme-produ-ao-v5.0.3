package work.notifique_me.nativeapp.auth

import android.app.Application
import android.os.Build
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import org.json.JSONObject
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import work.notifique_me.nativeapp.api.stringOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.NativeInboxNotificationDispatcher
import work.notifique_me.nativeapp.NativeInboxSyncScheduler
import work.notifique_me.nativeapp.NativeMessagingAvailability
import work.notifique_me.nativeapp.NativeFcmTokenSyncScheduler
import work.notifique_me.nativeapp.SharedPreferencesNativeInboxProgressStore

internal sealed interface AuthScreenState {
    data object Loading : AuthScreenState
    data object Unconfigured : AuthScreenState
    data class Login(val error: String? = null) : AuthScreenState
    class Challenge(val challenge: NativeLoginResult.DeviceAuthorizationRequired, val error: String? = null) : AuthScreenState
    data class SignedIn(
        val name: String,
        val role: String,
        val installationStatus: String? = null,
        val installationRevoked: Boolean = false,
        val installationRegistered: Boolean = false,
        val email: String = "",
        val userId: Long = 0L,
        val isOfflineCached: Boolean = false,
    ) : AuthScreenState
    data class Blocked(
        val message: String,
        val logoutPending: Boolean,
        val isConnectivityIssue: Boolean = false,
    ) : AuthScreenState
}

internal data class NativeDashboardMetric(val label: String, val value: String)

internal sealed interface NativeDashboardUiState {
    data object Hidden : NativeDashboardUiState
    data object Loading : NativeDashboardUiState
    data class Loaded(
        val metrics: List<NativeDashboardMetric> = emptyList(),
        /** tenant.getStats users */
        val users: Long = 0,
        val notifications: Long = 0,
        val pendingSchedules: Long = 0,
        val readRate: Int = 0,
        /** superadmin/reseller counters */
        val totalTenants: Long = 0,
        val totalUsers: Long = 0,
        val totalNotifications: Long = 0,
    ) : NativeDashboardUiState
    data class Failed(val message: String) : NativeDashboardUiState
}

internal class AuthViewModel internal constructor(
    application: Application,
    private val api: NativeAuthRemote?,
    sessionStore: SessionStore?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val restoreRetryDelayMs: Long = 1_500L,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi),
        sessionStore = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let { KeystoreSessionStore(application) },
    )

    private val manager = if (api != null && sessionStore != null) {
        NativeSessionManager(api, sessionStore, clock)
    } else null
    private val mutableState = MutableStateFlow<AuthScreenState>(AuthScreenState.Loading)
    val state = mutableState.asStateFlow()
    private val mutableDashboard = MutableStateFlow<NativeDashboardUiState>(NativeDashboardUiState.Hidden)
    val dashboardState = mutableDashboard.asStateFlow()
    private var dashboardBusy = false
    private var dashboardGeneration = 0
    private val mutableShell = MutableStateFlow<work.notifique_me.nativeapp.NativeShellInfo?>(null)
    val shellState = mutableShell.asStateFlow()
    private var shellGeneration = 0
    private var busy = false
    private var revalidating = false
    private var autoRegistering = false
    private var pendingEnsureRegistration = false
    private var boundFcmInstallationId: String? = null

    init {
        viewModelScope.launch {
            NativeSessionManager.sessionExpiredEvents.collect {
                if (!busy && mutableState.value is AuthScreenState.SignedIn) {
                    val hasActiveSession = withContext(Dispatchers.IO) {
                        runCatching { manager?.current() != null || manager?.hasPendingLogout() == true }.getOrDefault(false)
                    }
                    if (!hasActiveSession && mutableState.value is AuthScreenState.SignedIn) {
                        clearDashboard()
                        clearShell()
                        work.notifique_me.nativeapp.NativeAuthenticatedMediaCache.clear()
                        mutableState.value = AuthScreenState.Login("Sua sessão expirou. Entre novamente.")
                    }
                }
            }
        }
        restore()
    }

    fun restore() {
        if (api == null || manager == null) { mutableState.value = AuthScreenState.Unconfigured; return }
        perform { restoreOnIo(api, manager) }
    }

    /**
     * Revalidates an active session in the background on ON_START without setting
     * AuthScreenState.Loading. This preserves open forms, navigation state and file picker
     * results (e.g. OpenMultipleDocuments / GetContent) while still evicting revoked sessions.
     */
    fun revalidateIfSignedIn() {
        val currentState = mutableState.value
        if (currentState is AuthScreenState.Blocked) {
            restore()
            return
        }
        val signedIn = currentState as? AuthScreenState.SignedIn ?: return
        val remote = api ?: return
        val mgr = manager ?: return
        if (busy || revalidating) return
        revalidating = true
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    try {
                        val refreshed = restoreOnIo(remote, mgr)
                        if (refreshed is AuthScreenState.SignedIn) {
                            refreshed.copy(installationStatus = signedIn.installationStatus)
                        } else refreshed
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (error: NativeAuthException) {
                        if (mgr.hasPendingLogout()) {
                            AuthScreenState.Blocked("Saída pendente. Conecte-se para concluir a revogação.", true)
                        } else if (error.isUnauthorized && mgr.current() == null) {
                            AuthScreenState.Login("Sua sessão expirou. Entre novamente.")
                        } else if (error.isForbidden) {
                            AuthScreenState.Blocked(error.message ?: "Acesso não autorizado", false)
                        } else {
                            // Transient 429/502/503/504: keep active UI and persisted session intact.
                            null
                        }
                    } catch (_: java.io.IOException) {
                        // Brief offline return from picker/background: keep active UI intact.
                        null
                    } catch (_: Exception) {
                        null
                    }
                }
                if (next != null && (mutableState.value is AuthScreenState.SignedIn || next is AuthScreenState.Login)) {
                    if (next is AuthScreenState.Blocked || next is AuthScreenState.Login) {
                        clearDashboard()
                        clearShell()
                        work.notifique_me.nativeapp.NativeAuthenticatedMediaCache.clear()
                    }
                    mutableState.value = next
                }
            } finally {
                revalidating = false
            }
        }
    }

    private fun restoreOnIo(api: NativeAuthRemote, manager: NativeSessionManager): AuthScreenState {
        if (manager.hasPendingLogout()) {
            manager.logout()
            return AuthScreenState.Login()
        }
        manager.current() ?: return AuthScreenState.Login()
        var lastError: Exception? = null
        val retryDelays = longArrayOf(0L, restoreRetryDelayMs, restoreRetryDelayMs * 2L)
        for (delayMs in retryDelays) {
            if (delayMs > 0L) {
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw lastError ?: java.io.IOException("Interrompido")
                }
            }
            try {
                return profile(api, manager, manager.refreshIfNeeded())
            } catch (error: Exception) {
                val transient = error is java.io.IOException ||
                    (error is NativeAuthException && error.httpStatus in setOf(502, 503, 504))
                if (!transient || manager.hasPendingLogout() || manager.current() == null) throw error
                lastError = error
            }
        }
        val cached = manager.current()
        if (cached != null && cached.cachedUserId > 0L && cached.cachedRole != null) {
            return AuthScreenState.SignedIn(
                name = cached.cachedName ?: "Usuário",
                role = cached.cachedRole,
                installationRevoked = cached.installationRevoked,
                installationRegistered = cached.installationId != null && !cached.installationRevoked,
                email = cached.cachedEmail.orEmpty(),
                userId = cached.cachedUserId,
                isOfflineCached = true,
            )
        }
        throw lastError ?: java.io.IOException("Sem conexão")
    }

    private fun profile(api: NativeAuthRemote, manager: NativeSessionManager, session: NativeSession): AuthScreenState {
        var activeSession = session
        val response = try {
            api.me(activeSession)
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            activeSession = manager.refreshIfNeeded(activeSession.accessToken)
            try {
                api.me(activeSession)
            } catch (secondError: NativeAuthException) {
                if (secondError.isUnauthorized) {
                    manager.clearInvalidatedSession(activeSession.accessToken)
                }
                throw secondError
            }
        }
        val user = response.getJSONObject("user")
        val role = user.getString("role")
        require(role in setOf("user", "admin", "owner", "reseller"))
        // stringOrNull avoids org.json's optString("null") literal when the column is NULL.
        val name = user.stringOrNull("name") ?: user.stringOrNull("openId") ?: "Usuário"
        val email = user.stringOrNull("email").orEmpty()
        val userId = user.optLong("id", 0L)
        if (userId > 0L) {
            runCatching { manager.updateCachedProfile(userId, name, role, email) }
        }
        return AuthScreenState.SignedIn(
            name = name,
            role = role,
            installationRevoked = activeSession.installationRevoked,
            installationRegistered = activeSession.installationId != null && !activeSession.installationRevoked,
            email = email,
            userId = userId,
            isOfflineCached = false,
        )
    }

    /**
     * Loads only server-calculated indicators for the authenticated role. Authorization and
     * tenant scoping remain enforced by the existing tRPC procedures on the backend.
     */
    fun refreshDashboard() {
        val signedIn = mutableState.value as? AuthScreenState.SignedIn ?: return
        if (signedIn.role == "user") {
            mutableDashboard.value = NativeDashboardUiState.Hidden
            return
        }
        val mgr = manager ?: run {
            mutableDashboard.value = NativeDashboardUiState.Failed("Servidor não configurado.")
            return
        }
        if (dashboardBusy) return
        dashboardBusy = true
        val generation = ++dashboardGeneration
        mutableDashboard.value = NativeDashboardUiState.Loading
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(mgr))
                    fun objectResult(procedure: String): JSONObject =
                        client.query(procedure) as? JSONObject
                            ?: throw IllegalStateException("Resposta inválida do servidor.")
                    fun number(json: JSONObject, key: String): String =
                        json.optLong(key, 0L).toString()

                    when (signedIn.role) {
                        "admin" -> {
                            val stats = objectResult("tenant.getStats")
                            val overview = objectResult("tenant.adminOverview")
                            NativeDashboardUiState.Loaded(
                                metrics = listOf(
                                    NativeDashboardMetric("Usuários", number(stats, "users")),
                                    NativeDashboardMetric("Notificações", number(stats, "notifications")),
                                    NativeDashboardMetric("Grupos", number(stats, "groups")),
                                    NativeDashboardMetric("Agendamentos ativos", number(stats, "pendingSchedules")),
                                    NativeDashboardMetric("Entregas", number(stats, "deliveriesTotal")),
                                    NativeDashboardMetric("Taxa de leitura", "${stats.optInt("readRate", 0)}%"),
                                    NativeDashboardMetric("Usuários sem grupo", number(overview, "usersWithoutGroup")),
                                    NativeDashboardMetric("Usuários sem leitura", number(overview, "usersNeverRead")),
                                ),
                                users = stats.optLong("users", 0L),
                                notifications = stats.optLong("notifications", 0L),
                                pendingSchedules = stats.optLong("pendingSchedules", 0L),
                                readRate = stats.optInt("readRate", 0),
                                totalTenants = 1L,
                                totalUsers = stats.optLong("users", 0L),
                                totalNotifications = stats.optLong("notifications", 0L),
                            )
                        }
                        "owner" -> {
                            val stats = objectResult("superadmin.getStats")
                            NativeDashboardUiState.Loaded(
                                metrics = listOf(
                                    NativeDashboardMetric("Clientes (tenants)", number(stats, "totalTenants")),
                                    NativeDashboardMetric("Usuários", number(stats, "totalUsers")),
                                    NativeDashboardMetric("Notificações", number(stats, "totalNotifications")),
                                ),
                                totalTenants = stats.optLong("totalTenants", 0L),
                                totalUsers = stats.optLong("totalUsers", 0L),
                                totalNotifications = stats.optLong("totalNotifications", 0L),
                            )
                        }
                        "reseller" -> {
                            val stats = objectResult("reseller.getStats")
                            NativeDashboardUiState.Loaded(
                                metrics = listOf(
                                    NativeDashboardMetric("Clientes (tenants)", number(stats, "totalTenants")),
                                    NativeDashboardMetric("Usuários", number(stats, "totalUsers")),
                                ),
                                totalTenants = stats.optLong("totalTenants", 0L),
                                totalUsers = stats.optLong("totalUsers", 0L),
                            )
                        }
                        else -> NativeDashboardUiState.Loaded()
                    }
                }
                if (generation == dashboardGeneration) {
                    mutableDashboard.value = loaded
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (generation == dashboardGeneration) {
                    val message = when (error) {
                        is TrpcException -> when {
                            error.isUnauthorized -> "Sua sessão expirou. Entre novamente."
                            error.isForbidden -> "Seu perfil não tem acesso a estes indicadores."
                            error.isRateLimited -> "Muitas consultas. Aguarde e tente novamente."
                            else -> error.message ?: "Não foi possível carregar os indicadores."
                        }
                        is java.io.IOException -> "Sem conexão. Verifique a internet e tente novamente."
                        else -> "Não foi possível carregar os indicadores com segurança."
                    }
                    mutableDashboard.value = NativeDashboardUiState.Failed(message)
                }
            } finally {
                if (generation == dashboardGeneration) dashboardBusy = false
            }
        }
    }

    fun clearDashboard() {
        dashboardGeneration++
        dashboardBusy = false
        mutableDashboard.value = NativeDashboardUiState.Hidden
    }

    /**
     * Loads the same tenant subscription used by DashboardLayout.tsx to render the
     * brand, plan strip and the plan-gated navigation items.
     */
    fun refreshShell() {
        val signedIn = mutableState.value as? AuthScreenState.SignedIn
        if (signedIn == null || signedIn.role == "user") {
            clearShell()
            return
        }
        val mgr = manager ?: return
        val generation = ++shellGeneration
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching {
                    val client = TrpcClient(BuildConfig.API_ORIGIN, ManagedTrpcSessions(mgr))
                    (client.query("tenant.getSubscription") as? JSONObject)?.let { parseShellInfo(it, signedIn.role) }
                }.getOrNull()
            }
            if (generation == shellGeneration) mutableShell.value = info
        }
    }

    fun clearShell() {
        shellGeneration++
        mutableShell.value = null
    }

    private fun parseShellInfo(json: JSONObject, role: String): work.notifique_me.nativeapp.NativeShellInfo {
        val branding = json.optJSONObject("branding")
        val limits = json.optJSONObject("limits")
        val brandName = branding?.stringOrNull("brandName")
            ?: json.stringOrNull("name")
            ?: work.notifique_me.nativeapp.NATIVE_BRAND_FALLBACK
        val rawLogo = branding?.stringOrNull("brandLogoUrl")
        val resolvedLogo = when {
            rawLogo == null -> null
            rawLogo.startsWith("/") && !rawLogo.startsWith("//") && BuildConfig.API_ORIGIN.isNotBlank() ->
                BuildConfig.API_ORIGIN.trimEnd('/') + rawLogo
            else -> rawLogo
        }
        return work.notifique_me.nativeapp.NativeShellInfo(
            brandName = if (role == "owner") work.notifique_me.nativeapp.NATIVE_BRAND_FALLBACK else brandName,
            brandLogoUrl = resolvedLogo,
            brandPrimaryColor = branding?.stringOrNull("brandPrimaryColor"),
            supportPhone = branding?.stringOrNull("supportPhone"),
            plan = json.stringOrNull("plan"),
            status = json.stringOrNull("status"),
            daysRemaining = if (json.has("daysRemaining") && !json.isNull("daysRemaining")) json.optInt("daysRemaining") else null,
            scheduling = limits?.let { if (it.has("scheduling")) it.optBoolean("scheduling", true) else true } ?: true,
            deliveryReports = limits?.let { if (it.has("deliveryReports")) it.optBoolean("deliveryReports", true) else true } ?: true,
            isSuperAdmin = json.optBoolean("isSuperAdmin", false),
            tenantId = json.optLong("id").takeIf { it > 0 },
        )
    }

    fun login(loginId: String, password: String) {
        if (mutableState.value !is AuthScreenState.Login || api == null || manager == null) return
        perform {
            when (val result = api.login(loginId.trim(), password)) {
                is NativeLoginResult.Authenticated -> {
                    manager.save(result.session)
                    profile(api, manager, result.session)
                }
                is NativeLoginResult.DeviceAuthorizationRequired -> AuthScreenState.Challenge(result)
            }
        }
    }

    fun authorize(key: String) {
        val previous = mutableState.value as? AuthScreenState.Challenge ?: return
        if (api == null || manager == null) return
        perform(previous) {
            val session = api.authorizeDevice(previous.challenge.challengeToken, key, Build.MODEL)
            manager.save(session)
            profile(api, manager, session)
        }
    }

    fun cancelChallenge() {
        if (mutableState.value is AuthScreenState.Challenge) mutableState.value = AuthScreenState.Login()
    }

    // Registration is an explicit, foreground-only action. Do not tie a
    // permission grant to a remote subscription or assume delivery is enabled.
    fun registerInstallation() {
        val previous = mutableState.value as? AuthScreenState.SignedIn ?: return
        if (previous.installationRevoked) {
            mutableState.value = previous.copy(installationStatus = "Para registrar este aparelho novamente, saia da conta e entre outra vez.")
            return
        }
        val remote = api ?: return
        val mgr = manager ?: return
        perform {
            val session = mgr.refreshIfNeeded()
            // Revalidate the server-side installation on every explicit update.
            // The endpoint is idempotent for this authenticated session and returns
            // the same installation ID; a mismatch must never silently rebind local state.
            val registration = try {
                remote.registerInstallation(session)
            } catch (error: NativeAuthException) {
                if (!error.isUnauthorized) throw error
                remote.registerInstallation(mgr.refreshIfNeeded(session.accessToken))
            }
            // The authenticated server session is authoritative. This also repairs a stale
            // local installation ID after a server-side registration was recreated.
            mgr.bindInstallation(registration.installationId)
            val app = getApplication<Application>()
            work.notifique_me.nativeapp.NativeNotificationChannels.ensure(app)
            if (previous.role == "user" || previous.role == "admin") {
                seedBaselineWatermark(app, remote, mgr)
            }

            var statusMessage = "Aparelho registrado. A entrega remota está indisponível no servidor."
            if (NativeMessagingAvailability.hasDefaultApp(app)) {
                FirebaseMessaging.getInstance().isAutoInitEnabled = registration.transportEnabled
                if (registration.transportEnabled) {
                    statusMessage = when (work.notifique_me.nativeapp.NativeFcmDirectBinder.bindNow(app)) {
                        work.notifique_me.nativeapp.NativeFcmBindOutcome.BOUND -> {
                            boundFcmInstallationId = registration.installationId
                            "Aparelho registrado e sincronizado para receber alertas em tempo real."
                        }
                        work.notifique_me.nativeapp.NativeFcmBindOutcome.RETRYABLE_FAILURE -> {
                            NativeFcmTokenSyncScheduler.enqueue(app)
                            "Aparelho registrado. Sincronizando entrega remota em segundo plano…"
                        }
                        work.notifique_me.nativeapp.NativeFcmBindOutcome.PERMANENT_FAILURE -> {
                            boundFcmInstallationId = null
                            "Aparelho registrado, mas o servidor não aceitou o token de alertas. Saia e entre novamente."
                        }
                        work.notifique_me.nativeapp.NativeFcmBindOutcome.NOT_APPLICABLE ->
                            "Aparelho registrado. A entrega remota está indisponível nesta versão."
                    }
                } else {
                    boundFcmInstallationId = null
                }
            }
            previous.copy(
                installationStatus = statusMessage,
                installationRegistered = true,
            )
        }
    }

    /**
     * Silent, idempotent background enrollment for already-authenticated accounts.
     * Ensures newly logged-in, resumed, and restored users automatically register their session
     * installation and synchronously bind/refresh their FCM token once signed in without blocking UI.
     */
    fun ensureInstallationRegistered(forceTokenSync: Boolean = false) {
        val signedIn = mutableState.value as? AuthScreenState.SignedIn ?: return
        if (signedIn.installationRevoked || BuildConfig.API_ORIGIN.isBlank()) return
        val remote = api ?: return
        val mgr = manager ?: return
        if (busy) {
            pendingEnsureRegistration = true
            return
        }
        if (autoRegistering) return
        autoRegistering = true
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val registeredNow = withContext(Dispatchers.IO) {
                    runCatching {
                        work.notifique_me.nativeapp.NativeNotificationChannels.ensure(app)
                        val session = mgr.refreshIfNeeded()
                        val registration = try {
                            remote.registerInstallation(session)
                        } catch (error: NativeAuthException) {
                            if (!error.isUnauthorized) throw error
                            remote.registerInstallation(mgr.refreshIfNeeded(session.accessToken))
                        }
                        mgr.bindInstallation(registration.installationId)
                        if (signedIn.role == "user" || signedIn.role == "admin") {
                            seedBaselineWatermark(app, remote, mgr)
                        }
                        if (NativeMessagingAvailability.hasDefaultApp(app)) {
                            FirebaseMessaging.getInstance().isAutoInitEnabled = registration.transportEnabled
                            val notificationsReady = work.notifique_me.nativeapp.NativeNotificationChannels.isPermissionAndChannelReady(app)
                            val needsTokenBind = forceTokenSync ||
                                !signedIn.installationRegistered ||
                                boundFcmInstallationId != registration.installationId || !notificationsReady
                            if (registration.transportEnabled && needsTokenBind) {
                                when (work.notifique_me.nativeapp.NativeFcmDirectBinder.bindNow(app)) {
                                    work.notifique_me.nativeapp.NativeFcmBindOutcome.BOUND -> {
                                        boundFcmInstallationId = registration.installationId
                                    }
                                    work.notifique_me.nativeapp.NativeFcmBindOutcome.RETRYABLE_FAILURE -> {
                                        NativeFcmTokenSyncScheduler.enqueue(app)
                                    }
                                    else -> Unit
                                }
                            } else if (!registration.transportEnabled) {
                                boundFcmInstallationId = null
                            }
                        }
                        true
                    }.getOrDefault(false)
                }
                if (registeredNow) {
                    val current = mutableState.value as? AuthScreenState.SignedIn
                    if (current != null && current.userId == signedIn.userId && !current.installationRegistered) {
                        mutableState.value = current.copy(installationRegistered = true)
                    }
                }
            } finally {
                autoRegistering = false
            }
        }
    }

    private fun seedBaselineWatermark(app: Application, remote: NativeAuthRemote, mgr: NativeSessionManager) {
        val inboxRemote = remote as? NativeInboxRemote ?: return
        runCatching {
            val active = mgr.current() ?: return
            val installationId = active.installationId ?: return
            val progressStore = SharedPreferencesNativeInboxProgressStore(app)
            if (progressStore.read(installationId).initialized) return
            val page = inboxRemote.inbox(mgr.refreshIfNeeded(), limit = 1, beforeDeliveryId = null)
            val baseline = page.items.maxOfOrNull { it.deliveryId } ?: 0L
            work.notifique_me.nativeapp.NativeInboxSyncRunner.syncWatermarkFromForeground(app, baseline)
        }
    }

    fun revokeInstallation() {
        val previous = mutableState.value as? AuthScreenState.SignedIn ?: return
        if (!previous.installationRegistered) return
        val remote = api ?: return
        val mgr = manager ?: return
        perform {
            val session = mgr.refreshIfNeeded()
            try {
                remote.revokeInstallation(session)
            } catch (error: NativeAuthException) {
                if (!error.isUnauthorized) throw error
                remote.revokeInstallation(mgr.refreshIfNeeded(session.accessToken))
            }
            mgr.markInstallationRevoked()
            boundFcmInstallationId = null
            val app = getApplication<Application>()
            NativeFcmTokenSyncScheduler.cancel(app)
            if (NativeMessagingAvailability.hasDefaultApp(app)) {
                FirebaseMessaging.getInstance().isAutoInitEnabled = false
                runCatching { Tasks.await(FirebaseMessaging.getInstance().deleteToken()) }
            }
            previous.copy(installationStatus = "Registro revogado. Para registrar novamente, saia da conta e entre outra vez.", installationRevoked = true, installationRegistered = false)
        }
    }

    fun logout() {
        val mgr = manager ?: return
        val app = getApplication<Application>()
        perform {
            // Immediately sever local push/notification delivery & background workers
            // BEFORE network logout so offline logout or account switch never leaks alerts.
            runCatching { NativeFcmTokenSyncScheduler.cancel(app) }
            runCatching { NativeInboxSyncScheduler.cancelAll(app) }
            runCatching { NativeInboxNotificationDispatcher.clearOnLogout(app) }
            runCatching { SharedPreferencesNativeInboxProgressStore.clearAll(app) }
            runCatching { work.notifique_me.nativeapp.NativeAuthenticatedMediaCache.clear() }
            if (NativeMessagingAvailability.hasDefaultApp(app)) {
                runCatching {
                    FirebaseMessaging.getInstance().isAutoInitEnabled = false
                    Tasks.await(FirebaseMessaging.getInstance().deleteToken())
                }
            }
            mgr.logout()
            boundFcmInstallationId = null
            AuthScreenState.Login()
        }
    }

    private fun perform(previous: AuthScreenState.Challenge? = null, action: () -> AuthScreenState) {
        if (busy) return
        busy = true
        val hadSessionBeforeAction = mutableState.value is AuthScreenState.SignedIn ||
            mutableState.value is AuthScreenState.Loading ||
            mutableState.value is AuthScreenState.Blocked
        mutableState.value = AuthScreenState.Loading
        viewModelScope.launch {
            try {
                mutableState.value = withContext(Dispatchers.IO) {
                    try { action() }
                    catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (error: Exception) {
                        val message = when (error) {
                            is NativeAuthException -> if (error.isUnauthorized && hadSessionBeforeAction && previous == null) {
                                "Sua sessão expirou. Entre novamente."
                            } else {
                                error.message ?: "Falha na autenticação"
                            }
                            is java.io.IOException -> "Sem conexão. Verifique a internet e tente novamente."
                            else -> "Não foi possível concluir a operação com segurança."
                        }
                        val connectivityIssue = error is java.io.IOException ||
                            (error is NativeAuthException && error.isTransient)
                        try {
                            when {
                                manager?.hasPendingLogout() == true -> AuthScreenState.Blocked("Saída pendente. Conecte-se para concluir a revogação.", true)
                                manager?.current() != null -> AuthScreenState.Blocked(message, false, isConnectivityIssue = connectivityIssue)
                                previous != null -> AuthScreenState.Challenge(previous.challenge, message)
                                else -> AuthScreenState.Login(message)
                            }
                        } catch (_: Exception) {
                            AuthScreenState.Blocked("Armazenamento seguro indisponível.", false)
                        }
                    }
                }
            } finally {
                busy = false
                if (pendingEnsureRegistration) {
                    pendingEnsureRegistration = false
                    if (mutableState.value is AuthScreenState.SignedIn) {
                        ensureInstallationRegistered(forceTokenSync = true)
                    }
                }
            }
        }
    }
}

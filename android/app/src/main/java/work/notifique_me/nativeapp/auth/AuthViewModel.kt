package work.notifique_me.nativeapp.auth

import android.app.Application
import android.os.Build
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.gms.tasks.Tasks
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import org.json.JSONObject
import work.notifique_me.nativeapp.api.ManagedTrpcSessions
import work.notifique_me.nativeapp.api.TrpcClient
import work.notifique_me.nativeapp.api.TrpcException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.NativeMessagingAvailability

internal fun hasTenantScopedNotifications(tenantId: Int?): Boolean = tenantId != null && tenantId > 0

internal sealed interface AuthScreenState {
    data object Loading : AuthScreenState
    data object Unconfigured : AuthScreenState
    data class Login(val error: String? = null) : AuthScreenState
    class Challenge(val challenge: NativeLoginResult.DeviceAuthorizationRequired, val error: String? = null) : AuthScreenState
    data class SignedIn(val name: String, val role: String, val installationStatus: String? = null,
        val installationRevoked: Boolean = false, val installationRegistered: Boolean = false,
        val tenantId: Int? = null) : AuthScreenState
    data class Blocked(val message: String, val logoutPending: Boolean) : AuthScreenState
}

internal data class NativeDashboardMetric(val label: String, val value: String)

internal sealed interface NativeDashboardUiState {
    data object Hidden : NativeDashboardUiState
    data object Loading : NativeDashboardUiState
    data class Loaded(val metrics: List<NativeDashboardMetric>) : NativeDashboardUiState
    data class Failed(val message: String) : NativeDashboardUiState
}

internal class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi)
    private val manager = api?.let { NativeSessionManager(it, KeystoreSessionStore(application)) }
    private val mutableState = MutableStateFlow<AuthScreenState>(AuthScreenState.Loading)
    val state = mutableState.asStateFlow()
    private val mutableDashboard = MutableStateFlow<NativeDashboardUiState>(NativeDashboardUiState.Hidden)
    val dashboardState = mutableDashboard.asStateFlow()
    private var dashboardBusy = false
    private var dashboardGeneration = 0
    private var busy = false
    init { restore() }

    fun restore() {
        if (api == null || manager == null) { mutableState.value = AuthScreenState.Unconfigured; return }
        perform { restoreOnIo(api, manager) }
    }

    private fun restoreOnIo(api: NativeAuthApi, manager: NativeSessionManager): AuthScreenState {
        if (manager.hasPendingLogout()) {
            manager.logout()
            return AuthScreenState.Login()
        }
        manager.current() ?: return AuthScreenState.Login()
        return profile(api, manager, manager.refreshIfNeeded())
    }

    private fun profile(api: NativeAuthApi, manager: NativeSessionManager, session: NativeSession): AuthScreenState {
        val response = try { api.me(session) } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            api.me(manager.refreshIfNeeded(session.accessToken))
        }
        val user = response.getJSONObject("user")
        val role = user.getString("role")
        require(role in setOf("user", "admin", "owner", "reseller"))
        return AuthScreenState.SignedIn(user.optString("name").takeUnless { it.isBlank() || it == "null" }
            ?: user.getString("openId"), role, installationRevoked = session.installationRevoked,
            installationRegistered = session.installationId != null && !session.installationRevoked,
            tenantId = if (user.isNull("tenantId")) null else user.optInt("tenantId").takeIf { it > 0 })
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
                val metrics = withContext(Dispatchers.IO) {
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
                            listOf(
                                NativeDashboardMetric("Usuários", number(stats, "users")),
                                NativeDashboardMetric("Notificações", number(stats, "notifications")),
                                NativeDashboardMetric("Grupos", number(stats, "groups")),
                                NativeDashboardMetric("Agendamentos ativos", number(stats, "pendingSchedules")),
                                NativeDashboardMetric("Entregas", number(stats, "deliveriesTotal")),
                                NativeDashboardMetric("Taxa de leitura", "${stats.optInt("readRate", 0)}%"),
                                NativeDashboardMetric("Usuários sem grupo", number(overview, "usersWithoutGroup")),
                                NativeDashboardMetric("Usuários sem leitura", number(overview, "usersNeverRead")),
                            )
                        }
                        "owner" -> {
                            val stats = objectResult("superadmin.getStats")
                            listOf(
                                NativeDashboardMetric("Clientes (tenants)", number(stats, "totalTenants")),
                                NativeDashboardMetric("Usuários", number(stats, "totalUsers")),
                                NativeDashboardMetric("Notificações", number(stats, "totalNotifications")),
                            )
                        }
                        "reseller" -> {
                            val stats = objectResult("reseller.getStats")
                            listOf(
                                NativeDashboardMetric("Clientes (tenants)", number(stats, "totalTenants")),
                                NativeDashboardMetric("Usuários", number(stats, "totalUsers")),
                            )
                        }
                        else -> emptyList()
                    }
                }
                if (generation == dashboardGeneration) {
                    mutableDashboard.value = NativeDashboardUiState.Loaded(metrics)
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
        if (!NativeMessagingAvailability.hasDefaultApp(getApplication())) {
            mutableState.value = previous.copy(installationStatus = "Serviço de notificações remotas não configurado nesta versão.")
            return
        }
        val remote = api ?: return
        val mgr = manager ?: return
        perform {
            val session = mgr.refreshIfNeeded()
            // Reuse a registration if token binding previously failed; never create orphan
            // installations on repeated user attempts.
            if (session.installationId == null) {
                val installationId = try {
                    remote.registerInstallation(session)
                } catch (error: NativeAuthException) {
                    if (!error.isUnauthorized) throw error
                    remote.registerInstallation(mgr.refreshIfNeeded(session.accessToken))
                }
                mgr.bindInstallation(installationId)
            }
            // FCM credentials are tenant-scoped on the server. Global owner/reseller
            // accounts have no tenant and must not attempt a tenant token binding.
            if (!hasTenantScopedNotifications(previous.tenantId)) {
                FirebaseMessaging.getInstance().isAutoInitEnabled = false
                previous.copy(
                    installationStatus = "Registro do aparelho atualizado. Este perfil não está vinculado a um cliente para receber notificações remotas.",
                    installationRegistered = true,
                )
            } else {
                // Auto-init stays disabled until the user explicitly enrolls and the
                // token is bound to this authenticated server-side installation.
                val token = Tasks.await(FirebaseMessaging.getInstance().token)
                NativeFcmTokenBinder.bind(getApplication(), token)
                FirebaseMessaging.getInstance().isAutoInitEnabled = true
                previous.copy(installationStatus = "Aparelho registrado. A entrega remota continua desativada nesta versão.", installationRegistered = true)
            }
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
            if (NativeMessagingAvailability.hasDefaultApp(getApplication())) {
                FirebaseMessaging.getInstance().isAutoInitEnabled = false
            }
            previous.copy(installationStatus = "Registro revogado. Para registrar novamente, saia da conta e entre outra vez.", installationRevoked = true, installationRegistered = false)
        }
    }

    fun logout() {
        val mgr = manager ?: return
        perform {
            mgr.logout()
            if (NativeMessagingAvailability.hasDefaultApp(getApplication())) {
                FirebaseMessaging.getInstance().isAutoInitEnabled = false
            }
            AuthScreenState.Login()
        }
    }

    private fun perform(previous: AuthScreenState.Challenge? = null, action: () -> AuthScreenState) {
        if (busy) return
        busy = true
        mutableState.value = AuthScreenState.Loading
        viewModelScope.launch {
            try {
                mutableState.value = withContext(Dispatchers.IO) {
                    try { action() }
                    catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (error: Exception) {
                        val message = when (error) {
                            is NativeAuthException -> error.message ?: "Falha na autenticação"
                            is java.io.IOException -> "Sem conexão. Verifique a internet e tente novamente."
                            else -> "Não foi possível concluir a operação com segurança."
                        }
                        try {
                            when {
                                manager?.hasPendingLogout() == true -> AuthScreenState.Blocked("Saída pendente. Conecte-se para concluir a revogação.", true)
                                manager?.current() != null -> AuthScreenState.Blocked(message, false)
                                previous != null -> AuthScreenState.Challenge(previous.challenge, message)
                                else -> AuthScreenState.Login(message)
                            }
                        } catch (_: Exception) {
                            AuthScreenState.Blocked("Armazenamento seguro indisponível.", false)
                        }
                    }
                }
            } finally { busy = false }
        }
    }
}

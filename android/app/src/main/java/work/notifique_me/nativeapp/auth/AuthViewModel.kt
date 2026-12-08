package work.notifique_me.nativeapp.auth

import android.app.Application
import android.os.Build
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.gms.tasks.Tasks
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.BuildConfig
import work.notifique_me.nativeapp.NativeMessagingAvailability

internal sealed interface AuthScreenState {
    data object Loading : AuthScreenState
    data object Unconfigured : AuthScreenState
    data class Login(val error: String? = null) : AuthScreenState
    class Challenge(val challenge: NativeLoginResult.DeviceAuthorizationRequired, val error: String? = null) : AuthScreenState
    data class SignedIn(val name: String, val role: String, val installationStatus: String? = null,
        val installationRevoked: Boolean = false, val installationRegistered: Boolean = false) : AuthScreenState
    data class Blocked(val message: String, val logoutPending: Boolean) : AuthScreenState
}

internal class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi)
    private val manager = api?.let { NativeSessionManager(it, KeystoreSessionStore(application)) }
    private val mutableState = MutableStateFlow<AuthScreenState>(AuthScreenState.Loading)
    val state = mutableState.asStateFlow()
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
            installationRegistered = session.installationId != null && !session.installationRevoked)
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
            // Auto-init stays disabled until the user explicitly enrolls and the
            // token is bound to this authenticated server-side installation.
            val token = Tasks.await(FirebaseMessaging.getInstance().token)
            NativeFcmTokenBinder.bind(getApplication(), token)
            FirebaseMessaging.getInstance().isAutoInitEnabled = true
            previous.copy(installationStatus = "Aparelho registrado. A entrega remota continua desativada nesta versão.", installationRegistered = true)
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

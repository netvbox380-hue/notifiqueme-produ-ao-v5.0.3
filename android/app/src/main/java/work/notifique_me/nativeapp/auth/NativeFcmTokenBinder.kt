package work.notifique_me.nativeapp.auth

import android.content.Context
import work.notifique_me.nativeapp.BuildConfig

/** Binds a provider token only to an existing, active, authenticated installation. */
internal object NativeFcmTokenBinder {
    fun hasActiveInstallation(context: Context): Boolean = runCatching {
        KeystoreSessionStore(context.applicationContext).read()?.let {
            !it.logoutPending && !it.installationRevoked && it.installationId != null
        } == true
    }.getOrDefault(false)

    fun bind(context: Context, token: String) {
        require(token.matches(Regex("[!-~]{1,4096}")))
        val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi) ?: return
        val manager = NativeSessionManager(api, KeystoreSessionStore(context.applicationContext))
        val session = manager.current() ?: return
        // A callback queued before logout/revocation must never recreate a binding.
        if (session.installationId == null || session.installationRevoked) return
        val activeSession = manager.refreshIfNeeded()
        try {
            api.bindFcmToken(activeSession, token)
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            api.bindFcmToken(manager.refreshIfNeeded(activeSession.accessToken), token)
        }
    }
    /** Removes the remote token claim without revoking the device installation. */
    fun unbind(context: Context) {
        val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi) ?: return
        val manager = NativeSessionManager(api, KeystoreSessionStore(context.applicationContext))
        val session = manager.current() ?: return
        if (session.installationId == null || session.installationRevoked || session.logoutPending) return
        try {
            api.unbindFcmToken(manager.refreshIfNeeded())
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            api.unbindFcmToken(manager.refreshIfNeeded(session.accessToken))
        }
    }
}

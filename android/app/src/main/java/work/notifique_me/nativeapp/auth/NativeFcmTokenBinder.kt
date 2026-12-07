package work.notifique_me.nativeapp.auth

import android.content.Context
import work.notifique_me.nativeapp.BuildConfig

/** Binds a provider token only to an existing, active, authenticated installation. */
internal object NativeFcmTokenBinder {
    fun bind(context: Context, token: String) {
        require(token.matches(Regex("[!-~]{1,4096}")))
        val api = BuildConfig.API_ORIGIN.takeIf { it.isNotBlank() }?.let(::NativeAuthApi) ?: return
        val manager = NativeSessionManager(api, KeystoreSessionStore(context.applicationContext))
        val session = manager.current() ?: return
        if (session.installationId == null) return
        try {
            api.bindFcmToken(manager.refreshIfNeeded(), token)
        } catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
            api.bindFcmToken(manager.refreshIfNeeded(session.accessToken), token)
        }
    }
}

package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import work.notifique_me.nativeapp.auth.KeystoreSessionStore
import work.notifique_me.nativeapp.auth.NativeFcmTokenBinder

/** FCM carries an untrusted wake-up hint only; inbox data is fetched by an authenticated Worker. */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val session = runCatching { KeystoreSessionStore(applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending } ?: return
        if (!NativeInboxHint.admits(message.data, message.notification != null, session.installationId)) return

        // No FCM content is persisted or displayed. WorkManager receives no input data.
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }

    override fun onNewToken(token: String) {
        // FCM may rotate tokens. Rebind only when an authenticated local
        // session already contains the server-issued installation identifier.
        runCatching { NativeFcmTokenBinder.bind(applicationContext, token) }
    }

    override fun onDeletedMessages() {
        // A provider deletion callback is not an authenticated inbox hint.
        // The next valid inbox_changed hint or foreground refresh performs reconciliation.
    }
}

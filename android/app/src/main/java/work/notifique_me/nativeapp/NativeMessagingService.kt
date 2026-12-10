package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import work.notifique_me.nativeapp.auth.KeystoreSessionStore

/** FCM carries an untrusted wake-up hint only; inbox data is fetched by an authenticated Worker. */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val session = runCatching { KeystoreSessionStore(applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending || it.installationRevoked } ?: return
        if (!NativeInboxHint.admits(message.data, message.notification != null, session.installationId)) return

        // No FCM content is persisted or displayed. WorkManager receives no input data.
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }

    override fun onNewToken(token: String) {
        // Remote delivery is disabled in this release. A token refresh must not create
        // server-side credentials or trigger registration requests until transport is enabled.
        if (NativeFcmTransportPolicy.ENABLED) {
            runCatching { NativeFcmTokenSyncScheduler.enqueue(applicationContext) }
        }
    }

    override fun onDeletedMessages() {
        // FCM explicitly reports dropped messages: reconcile from the authenticated Inbox.
        // This callback carries no content and is safe to coalesce with normal sync work.
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }
}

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
        // Do not bind on the Firebase callback thread. WorkManager persists a constrained,
        // exponential-backoff attempt and fetches the current SDK token when it executes.
        // The worker reopens the encrypted session and refuses missing/revoked bindings.
        runCatching { NativeFcmTokenSyncScheduler.enqueue(applicationContext) }
    }

    override fun onDeletedMessages() {
        // FCM explicitly reports dropped messages: reconcile from the authenticated Inbox.
        // This callback carries no content and is safe to coalesce with normal sync work.
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }
}

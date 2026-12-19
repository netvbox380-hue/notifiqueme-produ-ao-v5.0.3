package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import work.notifique_me.nativeapp.auth.KeystoreSessionStore

/**
 * FCM carries a generic, non-sensitive notification plus an untrusted installation-bound
 * wake-up hint. Legacy AndroidConfig lets the system display the generic alert in background;
 * foreground callbacks wake the live Inbox. All message content is fetched only through the
 * authenticated Inbox API and reconciled by expedited WorkManager.
 */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val session = runCatching { KeystoreSessionStore(applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending || it.installationRevoked } ?: return
        if (!NativeInboxHint.admits(message.data, message.notification != null, session.installationId)) return

        runCatching { NativeNotificationChannels.ensure(applicationContext) }

        // Always wake any live foreground Inbox so open screens refresh and alert immediately.
        NativeInboxLiveEvents.emitInboxChanged()

        // Never fetch message content or perform network I/O in this callback. Android renders
        // the generic notification in background; foreground Inbox refresh and authenticated
        // reconciliation are handed to the live UI / expedited WorkManager.
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }

    override fun onNewToken(token: String) {
        if (NativeFcmTransportPolicy.ENABLED) {
            runCatching { NativeFcmTokenSyncScheduler.enqueue(applicationContext) }
        }
    }

    override fun onDeletedMessages() {
        // FCM explicitly reports dropped messages: reconcile from the authenticated Inbox.
        NativeInboxLiveEvents.emitInboxChanged()
        runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
    }
}

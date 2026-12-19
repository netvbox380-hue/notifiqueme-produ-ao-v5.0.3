package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import work.notifique_me.nativeapp.auth.KeystoreSessionStore

/**
 * FCM carries an untrusted wake-up hint only; inbox data is fetched over an authenticated
 * connection. When woken in background/killed/locked states, runs an immediate bounded
 * sync inside FCM's high-priority wake window and falls back to expedited WorkManager on
 * transient failures. When foregrounded, wakes the live Inbox immediately.
 */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val session = runCatching { KeystoreSessionStore(applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending || it.installationRevoked } ?: return
        if (!NativeInboxHint.admits(message.data, message.notification != null, session.installationId)) return

        runCatching { NativeNotificationChannels.ensure(applicationContext) }

        // Always wake any live foreground Inbox so open screens refresh and alert immediately.
        NativeInboxLiveEvents.emitInboxChanged()

        // Firebase gives onMessageReceived a short execution window. This payload is only
        // an authenticated-installation-bound wake-up hint, not message content, so the service
        // must not perform network reconciliation here. Hand off the authenticated Inbox fetch
        // to expedited WorkManager and return; WorkManager owns the longer process lifecycle.
        // In the foreground, the live Inbox also refreshes from NativeInboxLiveEvents.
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

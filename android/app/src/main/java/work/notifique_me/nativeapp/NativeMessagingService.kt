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

        if (NativeInboxProcessLifecycle.isForeground()) {
            // Foreground Inbox refreshes via NativeInboxLiveEvents; also schedule background
            // fallback in case the user backgrounds immediately before foreground refresh finishes.
            runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
            return
        }

        // Background / killed / locked screen: run authenticated sync immediately inside FCM's
        // high-priority execution window instead of waiting for deferred WorkManager standby slots.
        val outcome = runCatching {
            NativeInboxSyncCoordinator.run { NativeInboxSyncRunner.run(applicationContext) }
        }.getOrDefault(NativeInboxSyncOutcome.RETRY)
        if (outcome == NativeInboxSyncOutcome.RETRY) {
            runCatching { NativeInboxSyncScheduler.enqueue(applicationContext) }
        }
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

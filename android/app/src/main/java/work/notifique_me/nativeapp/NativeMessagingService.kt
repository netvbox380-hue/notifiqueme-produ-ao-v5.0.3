package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import work.notifique_me.nativeapp.auth.KeystoreSessionStore

/** Receiver foundation. Intentionally fail closed until authenticated enrollment
 * and local session binding are implemented. Do not log provider credentials.
 */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // FCM is only a wake-up hint. Match it against the encrypted active session.
        val session = runCatching { KeystoreSessionStore(applicationContext).read() }.getOrNull()
            ?.takeUnless { it.logoutPending } ?: return
        if (!NativeInboxHint.admits(message.data, message.notification != null, session.installationId)) return
        // No notification is posted and no message body is trusted here.
    }

    override fun onNewToken(token: String) {
        // Enrollment is explicitly initiated later. Never upload or persist
        // a token without an authenticated, authorized installation.
    }

    override fun onDeletedMessages() {
        // A provider hint is not authoritative inbox data.
    }
}

package work.notifique_me.nativeapp

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** Receiver foundation. Intentionally fail closed until authenticated enrollment
 * and local session binding are implemented. Do not log provider credentials.
 */
class NativeMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // No trusted installation is available yet. No notification is posted,
        // even for syntactically valid messages.
        if (!NativeInboxHint.admits(message.data, message.notification != null, null)) return
    }

    override fun onNewToken(token: String) {
        // Enrollment is explicitly initiated later. Never upload or persist
        // a token without an authenticated, authorized installation.
    }

    override fun onDeletedMessages() {
        // A provider hint is not authoritative inbox data.
    }
}

package work.notifique_me.nativeapp

import android.content.Context
import com.google.firebase.FirebaseApp

/** No implicit initialization or enrollment. The unconfigured CI APK remains usable. */
internal object NativeMessagingAvailability {
    fun hasDefaultApp(context: Context): Boolean =
        FirebaseApp.getApps(context.applicationContext).any { it.name == FirebaseApp.DEFAULT_APP_NAME }
}

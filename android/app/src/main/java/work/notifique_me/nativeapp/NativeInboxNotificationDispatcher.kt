package work.notifique_me.nativeapp

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.IOException
import work.notifique_me.nativeapp.auth.NativeInboxPage

internal interface NativeInboxNotificationLedger {
    fun hasPosted(deliveryId: Long): Boolean
    fun markPosted(deliveryId: Long)
}

/** Posts at most once per delivery ID; a crash after notify is safe because notify uses a stable tag. */
internal class NativeInboxNotificationGate(private val ledger: NativeInboxNotificationLedger) {
    @Synchronized
    fun postIfNew(deliveryId: Long, post: () -> Unit): Boolean {
        require(deliveryId > 0)
        if (ledger.hasPosted(deliveryId)) return false
        post()
        ledger.markPosted(deliveryId)
        return true
    }
}

internal object NativeInboxNotificationDispatcher {
    private const val PREFERENCES = "native_inbox_notification_ledger"
    private const val POSTED_IDS = "posted_delivery_ids"
    private const val MAX_RETAINED_IDS = 512
    private val dispatchLock = Any()

    fun dispatch(context: Context, page: NativeInboxPage) {
        val app = context.applicationContext
        // Permission/channel denial is an intentional suppression: consume the watermark so
        // granting permission later does not produce a burst of old notifications.
        if (!canPost(app)) return

        synchronized(dispatchLock) {
            val preferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            val ledger = object : NativeInboxNotificationLedger {
                override fun hasPosted(deliveryId: Long): Boolean =
                    preferences.getStringSet(POSTED_IDS, emptySet()).orEmpty().contains(deliveryId.toString())

                override fun markPosted(deliveryId: Long) {
                    val ids = preferences.getStringSet(POSTED_IDS, emptySet()).orEmpty()
                        .mapNotNullTo(mutableSetOf()) { it.toLongOrNull() }
                    ids += deliveryId
                    val retained = ids.sortedDescending().take(MAX_RETAINED_IDS).mapTo(mutableSetOf()) { it.toString() }
                    // If this commit fails, retrying posts the same stable notification tag,
                    // replacing rather than duplicating the visible notification.
                    if (!preferences.edit().putStringSet(POSTED_IDS, retained).commit()) {
                        throw IOException("Could not persist notification deduplication state")
                    }
                }
            }
            val gate = NativeInboxNotificationGate(ledger)
            val manager = app.getSystemService(NotificationManager::class.java)
            var failed = false
            page.items.asSequence().filterNot { it.isRead }.forEach { item ->
                try {
                    gate.postIfNew(item.deliveryId) {
                        manager.notify(
                            "inbox-delivery-${item.deliveryId}",
                            0,
                            NativeNotificationChannels.buildMessageAlert(app, item.deliveryId),
                        )
                    }
                } catch (_: Exception) {
                    // Keep the page cursor unchanged if any alert could not be posted or recorded.
                    // Successfully posted items are safe to replay through the stable tag + ledger.
                    failed = true
                }
            }
            if (failed) throw IOException("One or more inbox notifications could not be dispatched")
        }
    }

    fun clearOnLogout(context: Context) {
        val app = context.applicationContext
        synchronized(dispatchLock) {
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            runCatching { app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit() }
        }
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && NativeNotificationChannels.channelEnabled(context)
    }
}

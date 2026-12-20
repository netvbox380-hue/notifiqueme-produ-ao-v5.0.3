package work.notifique_me.nativeapp

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.IOException
import work.notifique_me.nativeapp.auth.NativeInboxPage

/** In-process wake-up signal emitted when FCM reports inbox changes while the app is open. */
internal object NativeInboxLiveEvents {
    private val mutableEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val events: SharedFlow<Unit> = mutableEvents.asSharedFlow()

    fun emitInboxChanged() {
        mutableEvents.tryEmit(Unit)
    }
}

/** Connects foreground FCM wake-ups to the authenticated Inbox refresh lifecycle. */
internal fun observeNativeInboxChanges(
    scope: kotlinx.coroutines.CoroutineScope,
    onInboxChanged: () -> Unit,
): kotlinx.coroutines.Job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
    NativeInboxLiveEvents.events.collect { onInboxChanged() }
}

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
    internal const val DELIVERY_TAG_PREFIX = "inbox-delivery-"
    private val dispatchLock = Any()

    fun deliveryTag(deliveryId: Long): String = "$DELIVERY_TAG_PREFIX$deliveryId"

    fun dispatch(context: Context, page: NativeInboxPage) {
        val app = context.applicationContext
        // Ensure the HIGH-importance channel exists BEFORE checking whether it is enabled.
        // Previously, waking up on a fresh install before visiting Settings saw getNotificationChannel()==null
        // and silently suppressed every alert.
        NativeNotificationChannels.ensure(app)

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
            val unreadItems = page.items.filterNot { it.isRead }.sortedBy { it.deliveryId }
            val effectiveUnreadCount = maxOf(page.unreadCount, unreadItems.size)
            var failed = false
            var postedAny = false
            unreadItems.forEach { item ->
                try {
                    val posted = gate.postIfNew(item.deliveryId) {
                        manager.notify(
                            deliveryTag(item.deliveryId),
                            0,
                            NativeNotificationChannels.buildMessageAlert(
                                context = app,
                                deliveryId = item.deliveryId,
                                notificationId = item.notificationId,
                                title = item.title,
                                body = item.content,
                                unreadCount = effectiveUnreadCount,
                            ),
                        )
                    }
                    if (posted) postedAny = true
                } catch (_: Exception) {
                    // Keep the page cursor unchanged if any alert could not be posted or recorded.
                    // Successfully posted items are safe to replay through the stable tag + ledger.
                    failed = true
                }
            }
            if (postedAny || activeDeliveryAlertCount(manager) > 1) {
                syncSummaryBadgeLocked(app, manager, effectiveUnreadCount)
            }
            if (failed) throw IOException("One or more inbox notifications could not be dispatched")
        }
    }

    /** Removes a read delivery from the shade and updates or clears the launcher badge. */
    fun cancelForDelivery(context: Context, deliveryId: Long, remainingUnreadCount: Int) {
        if (deliveryId <= 0) return
        val app = context.applicationContext
        synchronized(dispatchLock) {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            runCatching { manager.cancel(deliveryTag(deliveryId), 0) }
            if (remainingUnreadCount <= 0) {
                cancelAllInboxAlertsLocked(manager)
            } else {
                syncSummaryBadgeLocked(app, manager, remainingUnreadCount)
            }
        }
    }

    /** Reconciles tray notifications and launcher badge against latest server inbox state. */
    fun reconcileActiveAlerts(context: Context, readDeliveryIds: Set<Long>, remainingUnreadCount: Int) {
        val app = context.applicationContext
        synchronized(dispatchLock) {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (remainingUnreadCount <= 0) {
                cancelAllInboxAlertsLocked(manager)
                return
            }
            for (deliveryId in readDeliveryIds) {
                if (deliveryId > 0) {
                    runCatching { manager.cancel(deliveryTag(deliveryId), 0) }
                }
            }
            syncSummaryBadgeLocked(app, manager, remainingUnreadCount)
        }
    }

    /** Clears all active tray notifications (e.g. markAllAsRead / clearAll) while preserving dedup history. */
    fun cancelAllActive(context: Context) {
        val app = context.applicationContext
        synchronized(dispatchLock) {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            cancelAllInboxAlertsLocked(manager)
        }
    }

    fun clearOnLogout(context: Context) {
        val app = context.applicationContext
        synchronized(dispatchLock) {
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            runCatching { app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit() }
        }
    }

    private fun activeDeliveryAlertCount(manager: NotificationManager): Int = runCatching {
        manager.activeNotifications.count { it.tag?.startsWith(DELIVERY_TAG_PREFIX) == true }
    }.getOrDefault(0)

    private fun cancelAllInboxAlertsLocked(manager: NotificationManager) {
        runCatching {
            manager.cancel(NativeNotificationChannels.SUMMARY_TAG, NativeNotificationChannels.SUMMARY_ID)
            manager.activeNotifications
                .filter { it.tag?.startsWith(DELIVERY_TAG_PREFIX) == true || it.tag == NativeNotificationChannels.SUMMARY_TAG }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    private fun syncSummaryBadgeLocked(app: Context, manager: NotificationManager, unreadCount: Int) {
        if (unreadCount <= 0) {
            cancelAllInboxAlertsLocked(manager)
            return
        }
        val activeDeliveries = activeDeliveryAlertCount(manager)
        if (activeDeliveries >= 2 && canPost(app)) {
            runCatching {
                manager.notify(
                    NativeNotificationChannels.SUMMARY_TAG,
                    NativeNotificationChannels.SUMMARY_ID,
                    NativeNotificationChannels.buildSummaryNotification(app, unreadCount),
                )
            }
        } else {
            runCatching {
                manager.cancel(NativeNotificationChannels.SUMMARY_TAG, NativeNotificationChannels.SUMMARY_ID)
            }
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

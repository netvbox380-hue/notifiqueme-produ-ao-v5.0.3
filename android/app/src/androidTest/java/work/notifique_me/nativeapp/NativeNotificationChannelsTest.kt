package work.notifique_me.nativeapp

import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeNotificationChannelsTest {
    @Test fun createsHighImportanceChannelWithSoundVibrationAndBadgeIdempotently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        NativeNotificationChannels.ensure(context)
        NativeNotificationChannels.ensure(context)
        val channel = manager.getNotificationChannel(NativeNotificationChannels.MESSAGES)
        assertNotNull(channel)
        assertEquals("Mensagens e avisos", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue(channel.canShowBadge())
        assertTrue(channel.shouldVibrate())
        assertNotNull(channel.sound)
        assertNull(manager.getNotificationChannel(NativeNotificationChannels.LEGACY_MESSAGES_V1))
        assertEquals(1, manager.notificationChannels.count { it.id == NativeNotificationChannels.MESSAGES })
    }

    @Test fun groupSummaryIsExplicitlySilentWhileIndividualAlertsRemainAudible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val summary = NativeNotificationChannels.buildSummaryNotification(context, 2)
        assertEquals(NativeNotificationChannels.MESSAGES, summary.channelId)
        assertTrue(summary.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue(summary.flags and Notification.FLAG_INSISTENT == 0)
        assertEquals(NotificationCompat.GROUP_ALERT_CHILDREN, NotificationCompat.getGroupAlertBehavior(summary))
        val individual = NativeNotificationChannels.buildMessageAlert(context, deliveryId = 42L)
        assertEquals(NativeNotificationChannels.MESSAGES, individual.channelId)
        assertEquals(NotificationCompat.GROUP_ALERT_ALL, NotificationCompat.getGroupAlertBehavior(individual))
    }

    @Test fun actualAlertIsPrivateAndPublicVersionContainsOnlyGenericText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alert = NativeNotificationChannels.buildMessageAlert(context)
        assertEquals(NativeNotificationChannels.MESSAGES, alert.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, alert.visibility)
        assertEquals(Notification.CATEGORY_MESSAGE, alert.category)
        assertEquals("Notifique-me", alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Você tem um novo aviso.", alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val redacted = alert.publicVersion
        assertNotNull(redacted)
        assertEquals(Notification.VISIBILITY_PUBLIC, redacted.visibility)
        assertEquals("Notifique-me", redacted.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Abra o aplicativo para consultar seus avisos.", redacted.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNull(alert.contentIntent)
        assertNull(redacted.contentIntent)
    }

    @Test fun messageAlertWithDeliveryBuildsDeepLinkAndPreservesRedactedLockscreen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alert = NativeNotificationChannels.buildMessageAlert(
            context = context,
            deliveryId = 77L,
            notificationId = 500L,
            title = "Fatura disponível",
            body = "Sua fatura mensal já está disponível para consulta no painel.",
            unreadCount = 3,
        )
        assertEquals("Fatura disponível", alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(3, alert.number)
        assertNotNull(alert.contentIntent)
        val redacted = alert.publicVersion
        assertNotNull(redacted)
        assertEquals("Notifique-me", redacted.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Abra o aplicativo para consultar seus avisos.", redacted.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }
}

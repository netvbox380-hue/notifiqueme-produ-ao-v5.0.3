package work.notifique_me.nativeapp

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeNotificationChannelsTest {
    @Test fun createsChannelIdempotentlyWithoutPostingNotification() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        NativeNotificationChannels.ensure(context)
        NativeNotificationChannels.ensure(context)
        val channel = manager.getNotificationChannel(NativeNotificationChannels.MESSAGES)
        assertNotNull(channel)
        assertEquals("Mensagens e avisos", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        // Channel lockscreen override is owned by the OS, not the application.
        assertEquals(1, manager.notificationChannels.count { it.id == NativeNotificationChannels.MESSAGES })
    }
    @Test fun actualAlertIsPrivateAndPublicVersionContainsOnlyGenericText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alert = NativeNotificationChannels.buildMessageAlert(context)
        assertEquals(NativeNotificationChannels.MESSAGES, alert.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, alert.visibility)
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
}

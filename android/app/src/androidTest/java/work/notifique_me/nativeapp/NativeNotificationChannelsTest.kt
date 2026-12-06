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
    @Test fun createsPrivateChannelIdempotentlyWithoutPostingNotification() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        NativeNotificationChannels.ensure(context)
        NativeNotificationChannels.ensure(context)
        val channel = manager.getNotificationChannel(NativeNotificationChannels.MESSAGES)
        assertNotNull(channel)
        assertEquals("Mensagens e avisos", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertEquals(Notification.VISIBILITY_PRIVATE, channel.lockscreenVisibility)
        assertEquals(1, manager.notificationChannels.count { it.id == NativeNotificationChannels.MESSAGES })
    }
}

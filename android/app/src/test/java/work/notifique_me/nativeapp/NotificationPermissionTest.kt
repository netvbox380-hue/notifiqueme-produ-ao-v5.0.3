package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPermissionTest {
    @Test fun preAndroid13Enabled() {
        assertEquals(NotificationPermissionState.GRANTED,
            notificationPermissionState(32, true, false, false, false))
    }
    @Test fun preAndroid13Blocked() {
        assertEquals(NotificationPermissionState.BLOCKED,
            notificationPermissionState(32, false, false, false, false))
    }
    @Test fun android13FirstRequest() {
        assertEquals(NotificationPermissionState.REQUEST_REQUIRED,
            notificationPermissionState(33, false, false, false, false))
    }
    @Test fun android13Retry() {
        assertEquals(NotificationPermissionState.REQUEST_REQUIRED,
            notificationPermissionState(33, false, false, true, true))
    }
    @Test fun android13Denied() {
        assertEquals(NotificationPermissionState.BLOCKED,
            notificationPermissionState(33, false, false, true, false))
    }
    @Test fun android15Granted() {
        assertEquals(NotificationPermissionState.GRANTED,
            notificationPermissionState(35, true, true, true, false))
    }
    @Test fun android15DisabledInSettings() {
        assertEquals(NotificationPermissionState.BLOCKED,
            notificationPermissionState(35, false, true, true, false))
    }

    @Test fun fcmTransportRequiresRuntimePermissionOnAndroid13AndNewer() {
        assertFalse(notificationTransportAllowed(33, true, false, true))
        assertTrue(notificationTransportAllowed(33, true, true, true))
    }

    @Test fun fcmTransportRequiresAppNotificationsEnabledBeforeAndroid13Too() {
        assertFalse(notificationTransportAllowed(32, false, false, true))
        assertTrue(notificationTransportAllowed(32, true, false, true))
    }

    @Test fun fcmTransportRequiresAnEnabledNotificationChannel() {
        assertFalse(notificationTransportAllowed(35, true, true, false))
    }

    @Test fun fcmTransportCanBeReenabledAfterPermissionIsGrantedAgain() {
        assertFalse(notificationTransportAllowed(35, true, false, true))
        assertTrue(notificationTransportAllowed(35, true, true, true))
    }
}

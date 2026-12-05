package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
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
}

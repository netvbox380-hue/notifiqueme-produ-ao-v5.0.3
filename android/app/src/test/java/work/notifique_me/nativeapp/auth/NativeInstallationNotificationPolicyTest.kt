package work.notifique_me.nativeapp.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInstallationNotificationPolicyTest {
    @Test fun globalOwnerAndResellerWithoutTenantDoNotBindTenantFcmTokens() {
        assertFalse(hasTenantScopedNotifications(null))
        assertFalse(hasTenantScopedNotifications(0))
        assertFalse(hasTenantScopedNotifications(-1))
    }

    @Test fun tenantBoundAccountsMayBindTenantFcmTokens() {
        assertTrue(hasTenantScopedNotifications(1))
        assertTrue(hasTenantScopedNotifications(42))
    }
}

package work.notifique_me.nativeapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeAuthException
import java.io.IOException
import java.util.concurrent.ExecutionException

class NativeFcmTokenSyncPolicyTest {
    @Test fun remoteTokenBindingRemainsDisabledUntilTheBackendTransportIsEnabled() {
        assertFalse(NativeFcmTransportPolicy.ENABLED)
    }

    @Test fun retriesTransientNetworkAndServerFailures() {
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(IOException("offline")))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(ExecutionException(IOException("provider request failed"))))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(408, "timeout")))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(425, "too early")))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(429, "rate limited")))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(503, "unavailable")))
        assertTrue(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(599, "server error")))
    }

    @Test fun doesNotRetryRevokedOrPermanentFailures() {
        assertFalse(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(400, "bad request")))
        assertFalse(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(401, "unauthorized")))
        assertFalse(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(403, "forbidden")))
        assertFalse(NativeFcmTokenSyncPolicy.shouldRetry(NativeAuthException(404, "not found")))
        assertFalse(NativeFcmTokenSyncPolicy.shouldRetry(IllegalStateException("invalid local state")))
    }
}

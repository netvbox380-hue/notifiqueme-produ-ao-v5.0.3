package work.notifique_me.nativeapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeAuthException
import java.io.IOException

class NativeInboxSyncPolicyTest {
    @Test fun retriesTransportAndTransientServerFailures() {
        assertTrue(NativeInboxSyncPolicy.shouldRetry(IOException("offline")))
        assertTrue(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(408, "timeout")))
        assertTrue(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(425, "too early")))
        assertTrue(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(429, "rate limited")))
        assertTrue(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(503, "unavailable")))
        assertTrue(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(599, "server error")))
    }

    @Test fun doesNotRetryAuthenticationOrPermanentClientFailures() {
        assertFalse(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(400, "bad request")))
        assertFalse(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(401, "unauthorized")))
        assertFalse(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(403, "forbidden")))
        assertFalse(NativeInboxSyncPolicy.shouldRetry(NativeAuthException(404, "not found")))
        assertFalse(NativeInboxSyncPolicy.shouldRetry(IllegalStateException("invalid local state")))
    }
}

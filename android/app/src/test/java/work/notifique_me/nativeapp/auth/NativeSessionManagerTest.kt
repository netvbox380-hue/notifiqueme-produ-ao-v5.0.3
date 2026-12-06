package work.notifique_me.nativeapp.auth

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NativeSessionManagerTest {
    private val original = NativeSession("old.jwt", "A".repeat(43), null, 1000L)
    private val rotated = NativeSession("new.jwt", "B".repeat(42) + "A", null, 900000L)
    private class MemoryStore(var value: NativeSession?) : SessionStore {
        override fun read() = value
        override fun write(session: NativeSession) { value = session }
        override fun clear() { value = null }
    }
    @Test fun concurrentRefreshUsesOneRotation() {
        val store = MemoryStore(original)
        val calls = AtomicInteger()
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession { calls.incrementAndGet(); return rotated }
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store) { 1000L }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..16).map { pool.submit<NativeSession> { manager.refreshIfNeeded("old.jwt") } }
            tasks.forEach { assertEquals("new.jwt", it.get(5, TimeUnit.SECONDS).accessToken) }
            assertEquals(1, calls.get())
            assertSame(rotated, store.value)
        } finally { pool.shutdownNow() }
    }
    @Test fun offlineLogoutPersistsPendingStateAndRetries() {
        val store = MemoryStore(original)
        var offline = true
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession = error("Must not refresh pending logout")
            override fun logout(session: NativeSession) { if (offline) throw IOException("offline") }
        }
        val manager = NativeSessionManager(api, store)
        assertThrows(IOException::class.java) { manager.logout() }
        val restored = NativeSessionManager(api, store)
        assertTrue(restored.hasPendingLogout())
        assertNull(restored.current())
        assertThrows(NativeAuthException::class.java) { restored.refreshIfNeeded() }
        assertThrows(IllegalStateException::class.java) { restored.save(rotated) }
        assertTrue(SessionCodec.decode(SessionCodec.encode(store.value!!)).logoutPending)
        offline = false
        restored.logout()
        assertNull(store.value)
    }
    @Test fun unavailableAndForbiddenRefreshPreserveRevocationCapability() {
        val store = MemoryStore(original)
        var status = 503
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession = throw NativeAuthException(status, "failure")
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store) { 1000L }
        for (code in listOf(503, 429, 403)) {
            status = code
            assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
            assertSame(original, store.value)
        }
        status = 401
        assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
        assertNull(store.value)
    }
}

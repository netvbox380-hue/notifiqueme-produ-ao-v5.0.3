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
    @Test fun installationBindingIsPersistedAndClearedWithoutChangingSessionCredentials() {
        val store = MemoryStore(original)
        val manager = NativeSessionManager(object : SessionRemote {
            override fun refresh(session: NativeSession) = session
            override fun logout(session: NativeSession) {}
        }, store)
        val id = "123e4567-e89b-12d3-a456-426614174000"
        manager.bindInstallation(id)
        assertEquals(id, manager.current()!!.installationId)
        val restored = SessionCodec.decode(SessionCodec.encode(store.value!!))
        assertEquals(id, restored.installationId)
        assertEquals(original.refreshToken, restored.refreshToken)
        manager.clearInstallationBinding()
        assertNull(manager.current()!!.installationId)
        assertEquals(original.refreshToken, manager.current()!!.refreshToken)
    }


    @Test fun installationRevocationSurvivesVaultRestartAndBlocksRebinding() {
        val store = MemoryStore(original)
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession) = session
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store)
        val id = "123e4567-e89b-12d3-a456-426614174000"
        manager.bindInstallation(id)
        manager.markInstallationRevoked()

        assertNull(manager.current()!!.installationId)
        assertTrue(manager.current()!!.installationRevoked)
        val persisted = SessionCodec.decode(SessionCodec.encode(store.value!!))
        assertTrue(persisted.installationRevoked)
        val afterRestart = NativeSessionManager(api, MemoryStore(persisted))
        assertTrue(afterRestart.current()!!.installationRevoked)
        assertThrows(IllegalStateException::class.java) { afterRestart.bindInstallation(id) }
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
        var status = 429
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession = throw NativeAuthException(status, "failure")
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store) { 1000L }
        for (code in listOf(429, 403)) {
            status = code
            assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
            assertSame(original, store.value)
        }
        status = 401
        assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
        assertNull(store.value)
    }
    @Test fun ambiguousRefreshCannotReplayAfterProcessRestart() {
        for (failure in listOf(IOException("lost response"), NativeAuthException(503, "unavailable"),
            NativeAuthException(502, "invalid response"))) {
            val store = MemoryStore(original)
            var refreshCalls = 0
            var logoutToken: String? = null
            val api = object : SessionRemote {
                override fun refresh(session: NativeSession): NativeSession {
                    refreshCalls++
                    assertTrue(store.value!!.logoutPending)
                    throw failure
                }
                override fun logout(session: NativeSession) { logoutToken = session.refreshToken }
            }
            val manager = NativeSessionManager(api, store) { 1000L }
            assertThrows(Exception::class.java) { manager.refreshIfNeeded() }
            store.value = SessionCodec.decode(SessionCodec.encode(store.value!!))
            val restored = NativeSessionManager(api, store)
            assertTrue(restored.hasPendingLogout())
            assertNull(restored.current())
            assertThrows(NativeAuthException::class.java) { restored.refreshIfNeeded() }
            assertThrows(IllegalStateException::class.java) { restored.save(rotated) }
            assertEquals(1, refreshCalls)
            restored.logout()
            assertEquals(original.refreshToken, logoutToken)
            assertNull(store.value)
        }
    }

    @Test fun failureSavingRotatedCredentialPreservesOldRevocationRecord() {
        val backing = MemoryStore(original)
        val store = object : SessionStore {
            override fun read() = backing.read()
            override fun write(session: NativeSession) {
                if (session === rotated) throw IOException("disk failure")
                backing.write(session)
            }
            override fun clear() = backing.clear()
        }
        var revoked: String? = null
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession) = rotated
            override fun logout(session: NativeSession) { revoked = session.refreshToken }
        }
        val manager = NativeSessionManager(api, store) { 1000L }
        assertThrows(IOException::class.java) { manager.refreshIfNeeded() }
        assertNull(manager.current())
        assertTrue(manager.hasPendingLogout())
        assertEquals(original.refreshToken, backing.value!!.refreshToken)
        manager.logout()
        assertEquals(original.refreshToken, revoked)
        assertNull(backing.value)
    }
}

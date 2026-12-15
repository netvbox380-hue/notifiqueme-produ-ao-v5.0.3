package work.notifique_me.nativeapp.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeSession
import work.notifique_me.nativeapp.auth.NativeSessionManager
import work.notifique_me.nativeapp.auth.SessionRemote
import work.notifique_me.nativeapp.auth.SessionStore

/**
 * Cobre o comportamento do bridge contra o NativeSessionManager real, com um SessionRemote de
 * teste. Nenhuma destas provas inventa sessão: o armazenamento é o SessionStore injetado e a
 * rotação é a do manager.
 */
class ManagedTrpcSessionsTest {
    private val original = NativeSession("old.jwt", "A".repeat(43), "D".repeat(42) + "A", 120_000L)
    private val rotated = NativeSession("new.jwt", "B".repeat(42) + "A", "D".repeat(42) + "A", 900000L)

    private class MemoryStore(var value: NativeSession?) : SessionStore {
        override fun read() = value
        override fun write(session: NativeSession) { value = session }
        override fun clear() { value = null }
    }

    private fun remote(block: (NativeSession) -> NativeSession): SessionRemote = object : SessionRemote {
        override fun refresh(session: NativeSession) = block(session)
        override fun logout(session: NativeSession) {}
    }

    @Test fun returnsCurrentSessionWhenItIsStillValid() {
        val calls = AtomicInteger()
        val manager = NativeSessionManager(remote { calls.incrementAndGet(); rotated }, MemoryStore(original)) { 0L }
        val provider = ManagedTrpcSessions(manager)
        assertEquals("old.jwt", provider.current(null).accessToken)
        assertEquals(0, calls.get())
    }

    @Test fun rotatesOnceWhenRejectedTokenIsTheCurrentOne() {
        val calls = AtomicInteger()
        val manager = NativeSessionManager(remote { calls.incrementAndGet(); rotated }, MemoryStore(original)) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        assertEquals("new.jwt", provider.current("old.jwt").accessToken)
        assertEquals(1, calls.get())
    }

    @Test fun doesNotRotateAgainForAStaleRejectedToken() {
        val calls = AtomicInteger()
        val manager = NativeSessionManager(remote { calls.incrementAndGet(); rotated }, MemoryStore(original)) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        assertEquals("new.jwt", provider.current("old.jwt").accessToken)
        // O token apresentado não é mais o corrente: o manager devolve a sessão sem nova rotação.
        assertEquals("new.jwt", provider.current("old.jwt").accessToken)
        assertEquals(1, calls.get())
    }

    @Test fun concurrentCallersWithTheSameRejectedTokenConvergeToOneRotation() {
        val calls = AtomicInteger()
        val manager = NativeSessionManager(remote { calls.incrementAndGet(); rotated }, MemoryStore(original)) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..16).map { pool.submit<String> { provider.current("old.jwt").accessToken } }
            tasks.forEach { assertEquals("new.jwt", it.get(5, java.util.concurrent.TimeUnit.SECONDS)) }
            assertEquals(1, calls.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun propagatesUnauthorizedWhenThereIsNoSession() {
        val manager = NativeSessionManager(remote { rotated }, MemoryStore(null)) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        val error = assertThrows(NativeAuthException::class.java) { provider.current(null) }
        assertTrue(error.isUnauthorized)
    }

    @Test fun preservesActiveSessionOnTransientUnavailableRefreshFailure() {
        val store = MemoryStore(original)
        val manager = NativeSessionManager(remote { throw NativeAuthException(503, "indisponível") }, store) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        assertThrows(NativeAuthException::class.java) { provider.current("old.jwt") }
        // Falha transitória (503) não revoga nem apaga o cofre: a sessão permanece ativa para reconexão.
        assertEquals(false, manager.hasPendingLogout())
        assertEquals(original.refreshToken, manager.current()!!.refreshToken)
        assertEquals(original.refreshToken, store.value!!.refreshToken)
    }

    @Test fun clearsSessionOnlyOnDefinitiveUnauthorizedRefresh() {
        val store = MemoryStore(original)
        val manager = NativeSessionManager(remote { throw NativeAuthException(401, "expirado") }, store) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        val error = assertThrows(NativeAuthException::class.java) { provider.current("old.jwt") }
        assertTrue(error.isUnauthorized)
        assertEquals(null, store.value)
        assertEquals(null, manager.current())
    }

    @Test fun propagatesTransportFailureFromRefresh() {
        val manager = NativeSessionManager(remote { throw IOException("offline") }, MemoryStore(original)) { 120_000L }
        val provider = ManagedTrpcSessions(manager)
        assertThrows(IOException::class.java) { provider.current("old.jwt") }
    }
}

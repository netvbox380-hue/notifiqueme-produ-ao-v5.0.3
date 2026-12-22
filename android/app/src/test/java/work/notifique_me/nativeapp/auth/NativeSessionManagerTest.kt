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
    @Test fun transientRefreshFailuresPreserveSessionAcrossRestartAndRecover() {
        for (failure in listOf(
            IOException("offline"),
            NativeAuthException(503, "unavailable"),
            NativeAuthException(502, "invalid response"),
            NativeAuthException(504, "timeout"),
        )) {
            val store = MemoryStore(original)
            var shouldFail = true
            var refreshCalls = 0
            val api = object : SessionRemote {
                override fun refresh(session: NativeSession): NativeSession {
                    refreshCalls++
                    // Session must remain active (never converted into a logout tombstone) during refresh.
                    assertFalse(store.value!!.logoutPending)
                    if (shouldFail) throw failure
                    return rotated
                }
                override fun logout(session: NativeSession) { error("Transient refresh error must not revoke session") }
            }
            val manager = NativeSessionManager(api, store) { 1000L }
            assertThrows(Exception::class.java) { manager.refreshIfNeeded() }
            // Simulate process restart with persisted bytes.
            store.value = SessionCodec.decode(SessionCodec.encode(store.value!!))
            val restored = NativeSessionManager(api, store) { 1000L }
            assertFalse(restored.hasPendingLogout())
            assertEquals(original.refreshToken, restored.current()!!.refreshToken)

            // Once connectivity returns, the preserved refresh token rotates cleanly.
            shouldFail = false
            val refreshed = restored.refreshIfNeeded()
            assertEquals(rotated.accessToken, refreshed.accessToken)
            assertEquals(rotated.refreshToken, restored.current()!!.refreshToken)
            assertEquals(2, refreshCalls)
        }
    }

    @Test fun serverReplayOrExpiration401AfterLostResponseClearsSessionCleanly() {
        val store = MemoryStore(original)
        var calls = 0
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession {
                calls++
                // Attempt 1: network dropped right after server committed rotation.
                if (calls == 1) throw IOException("lost response after commit")
                // Attempt 2: server sees consumed refresh token, revokes session and responds 401.
                throw NativeAuthException(401, "Renovação não autorizada")
            }
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store) { 1000L }
        assertThrows(IOException::class.java) { manager.refreshIfNeeded() }
        assertFalse(manager.hasPendingLogout())
        assertEquals(original.refreshToken, manager.current()!!.refreshToken)

        val err = assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
        assertTrue(err.isUnauthorized)
        assertNull(store.value)
        assertNull(manager.current())
        assertFalse(manager.hasPendingLogout())
        // Clean vault allows a fresh login without stale-session collision.
        manager.save(rotated)
        assertEquals(rotated.refreshToken, manager.current()!!.refreshToken)
    }

    @Test fun logoutRecoversFromUnrecoverableLocalVaultError() {
        var cleared = false
        val brokenStore = object : SessionStore {
            override fun read(): NativeSession = throw IllegalStateException("Session key unavailable")
            override fun write(session: NativeSession) { error("should not write") }
            override fun clear() { cleared = true }
        }
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession) = error("unused")
            override fun logout(session: NativeSession) = error("cannot call remote logout without token")
        }
        val manager = NativeSessionManager(api, brokenStore)
        manager.logout()
        assertTrue(cleared)
    }

    @Test fun clearInvalidatedSessionClearsMatchingActiveTokenOnly() {
        val store = MemoryStore(original)
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession) = rotated
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store)
        assertFalse(manager.clearInvalidatedSession("different.jwt"))
        assertNotNull(store.value)
        assertTrue(manager.clearInvalidatedSession(original.accessToken))
        assertNull(store.value)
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

    @Test fun persistsPendingRefreshAttemptIdAcrossLostResponseAndRestartThenClearsAfterRecovery() {
        val store = MemoryStore(original)
        val seenAttemptIds = mutableListOf<String?>()
        var failFirst = true
        val third = NativeSession("third.jwt", "C".repeat(42) + "A", null, 1_800_000L)
        var successCount = 0
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession {
                seenAttemptIds += session.pendingRefreshAttemptId
                if (failFirst) {
                    failFirst = false
                    throw IOException("lost response after server commit")
                }
                successCount++
                return if (successCount == 1) rotated else third
            }
            override fun logout(session: NativeSession) {}
        }

        // First call persists pendingRefreshAttemptId BEFORE network call and retains it on IOException.
        val manager1 = NativeSessionManager(api, store) { 1_000L }
        assertThrows(IOException::class.java) { manager1.refreshIfNeeded() }
        val persistedAttempt = store.value?.pendingRefreshAttemptId
        assertNotNull(persistedAttempt)
        assertEquals(persistedAttempt, seenAttemptIds[0])

        // Simulate full process death / reboot via SessionCodec round-trip.
        store.value = SessionCodec.decode(SessionCodec.encode(store.value!!))
        assertEquals(persistedAttempt, store.value!!.pendingRefreshAttemptId)

        // Retry after restart MUST send the exact same clientRequestId and clear it upon saving rotated.
        val manager2 = NativeSessionManager(api, store) { 1_000L }
        val recovered = manager2.refreshIfNeeded()
        assertEquals(rotated.refreshToken, recovered.refreshToken)
        assertEquals(persistedAttempt, seenAttemptIds[1])
        assertNull(store.value!!.pendingRefreshAttemptId)

        // Next rotation must generate a brand-new attemptId.
        val manager3 = NativeSessionManager(api, store) { 900_000L }
        val next = manager3.refreshIfNeeded()
        assertEquals(third.refreshToken, next.refreshToken)
        assertNotNull(seenAttemptIds[2])
        assertNotEquals(persistedAttempt, seenAttemptIds[2])
        assertNull(store.value!!.pendingRefreshAttemptId)
    }

    @Test fun decodesLegacyV4SessionPayloadWithoutPendingRefreshAttemptId() {
        val buffer = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(buffer).use {
            it.writeByte(4)
            it.writeUTF(original.accessToken)
            it.writeUTF(original.refreshToken)
            it.writeBoolean(false)
            it.writeLong(original.accessExpiresAtMs)
            it.writeBoolean(false)
            it.writeBoolean(false)
            it.writeBoolean(false)
        }
        val decoded = SessionCodec.decode(buffer.toByteArray())
        assertEquals(original.accessToken, decoded.accessToken)
        assertEquals(original.refreshToken, decoded.refreshToken)
        assertNull(decoded.pendingRefreshAttemptId)
    }

    @Test fun decodesLegacyV5SessionPayloadAndPreservesCachedProfileAcrossRefresh() {
        val attempt = "C".repeat(42) + "A"
        val buffer = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(buffer).use {
            it.writeByte(5)
            it.writeUTF(original.accessToken)
            it.writeUTF(original.refreshToken)
            it.writeBoolean(false)
            it.writeLong(original.accessExpiresAtMs)
            it.writeBoolean(false)
            it.writeBoolean(false)
            it.writeBoolean(false)
            it.writeBoolean(true)
            it.writeUTF(attempt)
        }
        val legacy = SessionCodec.decode(buffer.toByteArray())
        assertEquals(attempt, legacy.pendingRefreshAttemptId)
        assertEquals(0L, legacy.cachedUserId)
        assertNull(legacy.cachedRole)

        val store = MemoryStore(original)
        val api = object : SessionRemote {
            override fun refresh(session: NativeSession) = rotated
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(api, store) { 1_000L }
        manager.updateCachedProfile(42L, "Admin Loja", "admin", "admin@loja.com")
        val afterRoundTrip = SessionCodec.decode(SessionCodec.encode(store.value!!))
        assertEquals(42L, afterRoundTrip.cachedUserId)
        assertEquals("Admin Loja", afterRoundTrip.cachedName)
        assertEquals("admin", afterRoundTrip.cachedRole)
        assertEquals("admin@loja.com", afterRoundTrip.cachedEmail)

        val refreshed = manager.refreshIfNeeded()
        assertEquals("new.jwt", refreshed.accessToken)
        assertEquals(42L, refreshed.cachedUserId)
        assertEquals("Admin Loja", refreshed.cachedName)
        assertEquals("admin", refreshed.cachedRole)
        assertEquals("admin@loja.com", refreshed.cachedEmail)
    }
}

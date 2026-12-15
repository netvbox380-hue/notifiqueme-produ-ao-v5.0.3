package work.notifique_me.nativeapp.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class KeystoreSessionStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = KeystoreSessionStore(context)
    private val file = File(context.noBackupFilesDir, "native-session.enc")
    private val alias = "notifique-me.native.session.aes.v1"
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val session = NativeSession("header.payload.signature", "A".repeat(43),
        "B".repeat(42) + "A", 123456789L)

    @Before fun reset() { store.clear() }
    @After fun clean() { store.clear() }

    @Test fun persistsAcrossInstancesAndDestroysKeyOnClear() {
        assertNull(store.read())
        store.write(session)
        assertTrue(keyStore().containsAlias(alias))
        val restored = KeystoreSessionStore(context).read()!!
        assertEquals(session.accessToken, restored.accessToken)
        assertEquals(session.refreshToken, restored.refreshToken)
        assertEquals(session.deviceToken, restored.deviceToken)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(session.refreshToken))
        store.clear()
        assertFalse(keyStore().containsAlias(alias))
        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test fun rejectsTamperedCiphertextAndMissingKey() {
        store.write(session)
        val original = file.readBytes()
        val changed = original.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        file.writeBytes(changed)
        assertThrows(Exception::class.java) { store.read() }
        file.writeBytes(original)
        keyStore().deleteEntry(alias)
        assertThrows(IllegalStateException::class.java) { store.read() }
        assertThrows(IllegalStateException::class.java) { store.write(session) }
    }

    @Test fun persistsLogoutTombstoneWithoutExposingActiveSession() {
        store.write(NativeSession(session.accessToken, session.refreshToken, session.deviceToken,
            session.accessExpiresAtMs, true))
        val remote = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession = error("Pending logout cannot refresh")
            override fun logout(session: NativeSession) {}
        }
        val manager = NativeSessionManager(remote, KeystoreSessionStore(context))
        assertTrue(manager.hasPendingLogout())
        assertNull(manager.current())
        assertThrows(NativeAuthException::class.java) { manager.refreshIfNeeded() }
        manager.logout()
        assertFalse(manager.hasPendingLogout())
        assertFalse(keyStore().containsAlias(alias))
    }

    @Test fun recoversLegacyAtomicBackupBeforeReading() {
        store.write(session)
        val backup = File(file.path + ".bak")
        assertTrue(file.renameTo(backup))
        assertEquals(session.refreshToken, KeystoreSessionStore(context).read()!!.refreshToken)
        assertTrue(file.exists())
        assertFalse(backup.exists())
    }

    @Test fun persistsTokenRotationAndSurvivesTransientRefreshFailureInKeystore() {
        val installationId = "123e4567-e89b-12d3-a456-426614174000"
        val initial = NativeSession(
            accessToken = "header.initial.sig",
            refreshToken = "A".repeat(43),
            deviceToken = "B".repeat(42) + "A",
            accessExpiresAtMs = 1_000L,
            installationId = installationId,
        )
        val rotated = NativeSession(
            accessToken = "header.rotated.sig",
            refreshToken = "C".repeat(42) + "A",
            deviceToken = "B".repeat(42) + "A",
            accessExpiresAtMs = 900_000L,
            installationId = installationId,
        )
        store.write(initial)

        var failTransient = true
        val remote = object : SessionRemote {
            override fun refresh(session: NativeSession): NativeSession {
                if (failTransient) throw java.io.IOException("network offline")
                return rotated
            }
            override fun logout(session: NativeSession) {}
        }

        // First instance hits offline IOException during refresh: session MUST remain active in Keystore!
        val firstManager = NativeSessionManager(remote, KeystoreSessionStore(context)) { 2_000L }
        assertThrows(java.io.IOException::class.java) { firstManager.refreshIfNeeded() }
        assertFalse(KeystoreSessionStore(context).read()!!.logoutPending)
        assertEquals(initial.refreshToken, KeystoreSessionStore(context).read()!!.refreshToken)

        // Fresh manager instance (simulating cold launch) reconnects and rotates atomically in Keystore!
        failTransient = false
        val restartedManager = NativeSessionManager(remote, KeystoreSessionStore(context)) { 2_000L }
        val active = restartedManager.refreshIfNeeded()
        assertEquals(rotated.accessToken, active.accessToken)
        assertEquals(rotated.refreshToken, active.refreshToken)
        assertEquals(installationId, active.installationId)

        // Third fresh store instance verifies rotated credentials survived on disk encrypted.
        val reopened = KeystoreSessionStore(context).read()!!
        assertEquals(rotated.accessToken, reopened.accessToken)
        assertEquals(rotated.refreshToken, reopened.refreshToken)
        assertEquals(rotated.deviceToken, reopened.deviceToken)
        assertEquals(installationId, reopened.installationId)
        assertFalse(reopened.logoutPending)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(rotated.refreshToken))
    }
}

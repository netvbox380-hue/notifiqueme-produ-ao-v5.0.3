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
}

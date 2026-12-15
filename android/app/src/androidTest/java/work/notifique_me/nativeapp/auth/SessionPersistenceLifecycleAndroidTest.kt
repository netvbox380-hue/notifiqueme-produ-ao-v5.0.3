package work.notifique_me.nativeapp.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Instrumentation verification of encrypted session persistence backed by AndroidKeyStore +
 * noBackupFilesDir.
 *
 * In standard CI runs (no instrumentation arg), runs a self-contained write -> reopen ->
 * rotate -> logout verification and cleans up.
 *
 * When invoked with `-e notifique_persistence_phase <phase>`, supports multi-invocation
 * real OS persistence testing across `am force-stop` and `adb reboot`:
 * - `seed`: writes encrypted session (user + device token + installationId) and keeps it persisted
 * - `verify_seed`: verifies seeded session survived force-stop / device reboot
 * - `rotate`: simulates refresh token rotation and keeps rotated session persisted
 * - `verify_rotated`: verifies rotated session survived force-stop / device reboot
 * - `logout_cleanup`: executes logout, verifies vault & Keystore alias destroyed
 */
@RunWith(AndroidJUnit4::class)
class SessionPersistenceLifecycleAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val alias = "notifique-me.native.session.aes.v1"
    private val file = File(context.noBackupFilesDir, "native-session.enc")

    private val installationId = "123e4567-e89b-12d3-a456-426614174000"
    private val seededSession = NativeSession(
        accessToken = "header.seeded.access",
        refreshToken = "R".repeat(42) + "A",
        deviceToken = "D".repeat(42) + "A",
        accessExpiresAtMs = 1_800_000_000_000L,
        installationId = installationId,
    )
    private val rotatedSession = NativeSession(
        accessToken = "header.rotated.access",
        refreshToken = "N".repeat(42) + "A",
        deviceToken = "D".repeat(42) + "A",
        accessExpiresAtMs = 1_800_000_900_000L,
        installationId = installationId,
    )

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Test
    fun persistedSessionSurvivesLifecyclePhasesAndClearsOnLogout() {
        val phase = args.getString("notifique_persistence_phase")
        val store = KeystoreSessionStore(context)

        when (phase) {
            "seed" -> {
                store.clear()
                val manager = NativeSessionManager(noopRemote(), store)
                manager.save(seededSession)
                assertTrue(keyStore().containsAlias(alias))
                assertTrue(file.exists())
                assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains(seededSession.refreshToken))
            }
            "verify_seed" -> {
                val restored = KeystoreSessionStore(context).read()
                assertNotNull("Expected seeded session to survive process stop / reboot", restored)
                assertEquals(seededSession.accessToken, restored!!.accessToken)
                assertEquals(seededSession.refreshToken, restored.refreshToken)
                assertEquals(seededSession.deviceToken, restored.deviceToken)
                assertEquals(installationId, restored.installationId)
                assertFalse(restored.logoutPending)
            }
            "rotate" -> {
                val manager = NativeSessionManager(
                    object : SessionRemote {
                        override fun refresh(session: NativeSession): NativeSession {
                            assertEquals(seededSession.refreshToken, session.refreshToken)
                            return rotatedSession
                        }
                        override fun logout(session: NativeSession) {}
                    },
                    KeystoreSessionStore(context),
                ) { seededSession.accessExpiresAtMs + 60_000L }
                val updated = manager.refreshIfNeeded()
                assertEquals(rotatedSession.refreshToken, updated.refreshToken)
            }
            "verify_rotated" -> {
                val restored = KeystoreSessionStore(context).read()
                assertNotNull("Expected rotated session to survive process stop / reboot", restored)
                assertEquals(rotatedSession.accessToken, restored!!.accessToken)
                assertEquals(rotatedSession.refreshToken, restored.refreshToken)
                assertEquals(rotatedSession.deviceToken, restored.deviceToken)
                assertEquals(installationId, restored.installationId)
                assertFalse(restored.logoutPending)
            }
            "logout_cleanup" -> {
                var revokedToken: String? = null
                val manager = NativeSessionManager(
                    object : SessionRemote {
                        override fun refresh(session: NativeSession) = error("Must not refresh on logout")
                        override fun logout(session: NativeSession) { revokedToken = session.refreshToken }
                    },
                    KeystoreSessionStore(context),
                )
                manager.logout()
                assertEquals(rotatedSession.refreshToken, revokedToken)
                assertNull(KeystoreSessionStore(context).read())
                assertFalse(keyStore().containsAlias(alias))
                assertFalse(file.exists())
            }
            else -> {
                // Default self-contained CI run: seed -> verify -> rotate -> verify -> logout -> clean.
                store.clear()
                try {
                    val manager1 = NativeSessionManager(noopRemote(), store)
                    manager1.save(seededSession)
                    val readBack = KeystoreSessionStore(context).read()!!
                    assertEquals(seededSession.refreshToken, readBack.refreshToken)

                    val manager2 = NativeSessionManager(
                        object : SessionRemote {
                            override fun refresh(session: NativeSession) = rotatedSession
                            override fun logout(session: NativeSession) {}
                        },
                        KeystoreSessionStore(context),
                    ) { seededSession.accessExpiresAtMs + 60_000L }
                    assertEquals(rotatedSession.refreshToken, manager2.refreshIfNeeded().refreshToken)
                    assertEquals(rotatedSession.refreshToken, KeystoreSessionStore(context).read()!!.refreshToken)

                    manager2.logout()
                    assertNull(KeystoreSessionStore(context).read())
                    assertFalse(keyStore().containsAlias(alias))
                } finally {
                    store.clear()
                }
            }
        }
    }

    private fun noopRemote(): SessionRemote = object : SessionRemote {
        override fun refresh(session: NativeSession) = session
        override fun logout(session: NativeSession) {}
    }
}

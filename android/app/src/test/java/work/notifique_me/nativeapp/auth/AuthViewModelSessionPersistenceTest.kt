package work.notifique_me.nativeapp.auth

import android.app.Application
import android.os.Looper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * End-to-end persistence lifecycle tests for AuthViewModel + NativeSessionManager + SessionCodec:
 * - Login -> secure persistence -> full ViewModel/process recreation -> automatic restore
 * - Expired access token -> silent refresh rotation -> automatic restore
 * - Transient offline / 502 / 503 during cold launch -> session preserved -> auto-recovery on reconnect
 * - Expired / revoked session (401) -> clean transition to Login without loops -> fresh login succeeds
 * - Explicit logout -> remote revocation + vault clear -> relaunch shows Login
 * - Multi-account switch (Account A -> logout -> Account B -> relaunch restores only B)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthViewModelSessionPersistenceTest {

    private class DiskBackedTestStore : SessionStore {
        var persistedBytes: ByteArray? = null

        override fun read(): NativeSession? = persistedBytes?.let(SessionCodec::decode)

        override fun write(session: NativeSession) {
            persistedBytes = SessionCodec.encode(session)
        }

        override fun clear() {
            persistedBytes = null
        }
    }

    private open class FakeNativeAuthRemote(
        private val nowMs: AtomicLong,
    ) : NativeAuthRemote {
        var offline: Boolean = false
        var transient503Count: Int = 0
        var sessionRevokedOnServer: Boolean = false
        var activeRefreshToken: String? = null
        var activeAccessToken: String? = null
        var activeAccessExpiresAtMs: Long = 0L
        var activeDeviceToken: String? = null
        var activeUserJson: JSONObject = userJson(10L, "Usuario A", "user", "a@test.local")
        var loginCalls = 0
        var refreshCalls = 0
        var logoutCalls = 0
        var meCalls = 0
        private var tokenSeq = 1

        private fun nextOpaque(prefixChar: Char): String {
            val idx = tokenSeq++
            val body = (prefixChar.toString().repeat(36) + idx.toString().padStart(6, '0')).take(42)
            return body + "A"
        }

        override fun login(loginId: String, password: String): NativeLoginResult {
            loginCalls++
            if (offline) throw IOException("offline")
            val isAdmin = loginId.startsWith("admin")
            if (isAdmin) {
                return NativeLoginResult.DeviceAuthorizationRequired(
                    challengeToken = "challenge-" + nextOpaque('C'),
                    setupRequired = false,
                    initialAuthorizationKey = null,
                    message = "Informe sua chave",
                )
            }
            activeUserJson = when (loginId) {
                "userb" -> userJson(20L, "Usuario B", "user", "b@test.local")
                else -> userJson(10L, "Usuario A", "user", "a@test.local")
            }
            val access = "access.jwt.${tokenSeq++}"
            val refresh = nextOpaque('R')
            val expires = nowMs.get() + 900_000L
            activeAccessToken = access
            activeRefreshToken = refresh
            activeAccessExpiresAtMs = expires
            activeDeviceToken = null
            sessionRevokedOnServer = false
            return NativeLoginResult.Authenticated(NativeSession(access, refresh, null, expires))
        }

        override fun authorizeDevice(challengeToken: String, authorizationKey: String, deviceName: String): NativeSession {
            if (offline) throw IOException("offline")
            activeUserJson = userJson(1L, "Admin A", "admin", "admin@test.local")
            val access = "admin.jwt.${tokenSeq++}"
            val refresh = nextOpaque('K')
            val device = nextOpaque('D')
            val expires = nowMs.get() + 900_000L
            activeAccessToken = access
            activeRefreshToken = refresh
            activeAccessExpiresAtMs = expires
            activeDeviceToken = device
            sessionRevokedOnServer = false
            return NativeSession(access, refresh, device, expires)
        }

        override fun refresh(session: NativeSession): NativeSession {
            refreshCalls++
            if (offline) throw IOException("offline")
            if (transient503Count > 0) {
                transient503Count--
                throw NativeAuthException(503, "Serviço temporariamente indisponível")
            }
            if (sessionRevokedOnServer || session.refreshToken != activeRefreshToken || session.deviceToken != activeDeviceToken) {
                throw NativeAuthException(401, "Renovação não autorizada")
            }
            val newAccess = "access.jwt.${tokenSeq++}"
            val newRefresh = nextOpaque('R')
            val newExpires = nowMs.get() + 900_000L
            activeAccessToken = newAccess
            activeRefreshToken = newRefresh
            activeAccessExpiresAtMs = newExpires
            return NativeSession(
                accessToken = newAccess,
                refreshToken = newRefresh,
                deviceToken = session.deviceToken,
                accessExpiresAtMs = newExpires,
                installationId = session.installationId,
                installationRevoked = session.installationRevoked,
            )
        }

        override fun me(session: NativeSession): JSONObject {
            meCalls++
            if (offline) throw IOException("offline")
            if (transient503Count > 0) {
                transient503Count--
                throw NativeAuthException(503, "Serviço temporariamente indisponível")
            }
            if (sessionRevokedOnServer ||
                session.accessToken != activeAccessToken ||
                session.deviceToken != activeDeviceToken ||
                nowMs.get() >= activeAccessExpiresAtMs
            ) {
                throw NativeAuthException(401, "Sessão inválida ou revogada")
            }
            return JSONObject().put("user", activeUserJson)
        }

        override fun registerInstallation(session: NativeSession): NativeInstallationRegistration =
            NativeInstallationRegistration("123e4567-e89b-12d3-a456-426614174000", false)

        override fun revokeInstallation(session: NativeSession) {}

        override fun logout(session: NativeSession) {
            logoutCalls++
            if (offline) throw IOException("offline")
            sessionRevokedOnServer = true
            activeRefreshToken = null
            activeAccessToken = null
        }

        companion object {
            fun userJson(id: Long, name: String, role: String, email: String): JSONObject =
                JSONObject()
                    .put("id", id)
                    .put("openId", email)
                    .put("name", name)
                    .put("role", role)
                    .put("email", email)
        }
    }

    private fun app(): Application = RuntimeEnvironment.getApplication()

    private fun waitForState(
        vm: AuthViewModel,
        timeoutMs: Long = 5_000L,
        predicate: (AuthScreenState) -> Boolean,
    ): AuthScreenState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val current = vm.state.value
            if (predicate(current)) return current
            Thread.sleep(15)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val finalState = vm.state.value
        if (predicate(finalState)) return finalState
        throw AssertionError("Timed out waiting for AuthScreenState; last state was $finalState")
    }

    @Test
    fun loginPersistsAndRestoresAutomaticallyAcrossProcessRestartAndExpiredAccessToken() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        // First launch: no persisted session -> Login.
        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }

        // User signs in once.
        firstLaunch.login("usera", "SenhaForte#123")
        val signedIn = waitForState(firstLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario A", signedIn.name)
        assertEquals("user", signedIn.role)
        assertNotNull(store.persistedBytes)

        // Simulate app closed / force-stopped & reopened 5 minutes later (access token still valid).
        clock.addAndGet(5 * 60_000L)
        val secondLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val restoredImmediate = waitForState(secondLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario A", restoredImmediate.name)
        assertEquals(1, remote.loginCalls)
        assertEquals(0, remote.refreshCalls)

        // Simulate device closed / rebooted 3 hours later (15-min access token expired, 30-day session still valid).
        clock.addAndGet(3 * 60 * 60_000L)
        val thirdLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val restoredAfterExpiry = waitForState(thirdLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario A", restoredAfterExpiry.name)
        assertEquals(1, remote.loginCalls)
        assertEquals(1, remote.refreshCalls)
        assertEquals(0, remote.logoutCalls)
    }

    @Test
    fun adminWithTrustedDeviceRestoresAutomaticallyAcrossRestartsAndTransientOutages() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }

        // Admin logs in + completes device authorization ONCE.
        firstLaunch.login("admin1", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.Challenge }
        firstLaunch.authorize("ABCD-EFGH-IJKL-MNOP")
        val adminSignedIn = waitForState(firstLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("admin", adminSignedIn.role)
        assertNotNull(store.read()?.deviceToken)

        // 2 hours later, Render cold-start produces ONE transient 503 during refresh -> automatic retry recovers!
        clock.addAndGet(2 * 60 * 60_000L)
        remote.transient503Count = 1
        val secondLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val recovered = waitForState(secondLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Admin A", recovered.name)
        assertEquals(0, remote.logoutCalls)

        // 2 hours later, phone starts completely offline -> WITH cached profile, app opens cleanly
        // in offline-cached mode without locking out the user or losing the session.
        clock.addAndGet(2 * 60 * 60_000L)
        remote.offline = true
        val offlineLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val cachedSignedIn = waitForState(offlineLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Admin A", cachedSignedIn.name)
        assertEquals("admin", cachedSignedIn.role)
        assertTrue(cachedSignedIn.isOfflineCached)
        assertNotNull(store.read())
        assertFalse(store.read()!!.logoutPending)

        // Internet returns -> revalidateIfSignedIn() refreshes silently to live online state!
        remote.offline = false
        offlineLaunch.revalidateIfSignedIn()
        val restoredOnline = waitForState(offlineLaunch) {
            it is AuthScreenState.SignedIn && !it.isOfflineCached
        } as AuthScreenState.SignedIn
        assertEquals("Admin A", restoredOnline.name)
        assertEquals(1, remote.loginCalls)
        assertEquals(0, remote.logoutCalls)
    }

    @Test
    fun legacySessionWithoutCachedProfileBlocksSafelyOfflineAndRecoversOnline() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        firstLaunch.login("admin1", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.Challenge }
        firstLaunch.authorize("ABCD-EFGH-IJKL-MNOP")
        waitForState(firstLaunch) { it is AuthScreenState.SignedIn }

        // Strip cached profile to simulate an upgraded v5 vault already on disk.
        val existing = store.read()!!
        store.write(
            NativeSession(
                accessToken = existing.accessToken,
                refreshToken = existing.refreshToken,
                deviceToken = existing.deviceToken,
                accessExpiresAtMs = existing.accessExpiresAtMs,
                logoutPending = false,
                installationId = existing.installationId,
                installationRevoked = existing.installationRevoked,
            ),
        )
        remote.offline = true
        val offlineLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val blocked = waitForState(offlineLaunch) { it is AuthScreenState.Blocked } as AuthScreenState.Blocked
        assertFalse(blocked.logoutPending)
        assertTrue(blocked.isConnectivityIssue)
        assertNotNull(store.read())

        remote.offline = false
        offlineLaunch.restore()
        val recovered = waitForState(offlineLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Admin A", recovered.name)
        assertFalse(recovered.isOfflineCached)
        assertEquals(1L, store.read()!!.cachedUserId)
    }

    @Test
    fun offlineCachedSessionStillEvictsToLoginWhenServerRevokesSession() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        firstLaunch.login("usera", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.SignedIn }

        remote.offline = true
        val offlineLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val cached = waitForState(offlineLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertTrue(cached.isOfflineCached)

        remote.offline = false
        remote.sessionRevokedOnServer = true
        offlineLaunch.revalidateIfSignedIn()
        val loginState = waitForState(offlineLaunch) { it is AuthScreenState.Login } as AuthScreenState.Login
        assertEquals("Sua sessão expirou. Entre novamente.", loginState.error)
        assertNull(store.read())
    }

    @Test
    fun revokedOrExpiredSessionRoutesCleanlyToLoginAndAllowsFreshLogin() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        firstLaunch.login("usera", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.SignedIn }

        // Session revoked remotely on server -> next relaunch clears vault & goes cleanly to Login.
        remote.sessionRevokedOnServer = true
        val afterRevocation = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val loginState = waitForState(afterRevocation) { it is AuthScreenState.Login } as AuthScreenState.Login
        assertNull(store.read())
        assertEquals("Sua sessão expirou. Entre novamente.", loginState.error)

        // Fresh login immediately succeeds with no stale-session error.
        afterRevocation.login("userb", "SenhaForte#123")
        val userB = waitForState(afterRevocation) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario B", userB.name)
        assertEquals(20L, userB.userId)
    }

    @Test
    fun explicitLogoutClearsSessionAndMultiAccountSwitchIsolatesAccounts() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        firstLaunch.login("usera", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.SignedIn }

        // Explicit logout revokes on server and clears persisted session.
        firstLaunch.logout()
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        assertNull(store.persistedBytes)
        assertEquals(1, remote.logoutCalls)

        // Reopening app after logout MUST stay on Login.
        val afterLogoutLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(afterLogoutLaunch) { it is AuthScreenState.Login }

        // Account B logs in and relaunches -> restores Account B cleanly without any Account A state.
        afterLogoutLaunch.login("userb", "SenhaForte#123")
        val signedInB = waitForState(afterLogoutLaunch) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario B", signedInB.name)
        assertEquals(20L, signedInB.userId)

        val relaunchB = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val restoredB = waitForState(relaunchB) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario B", restoredB.name)
        assertEquals(20L, restoredB.userId)
    }

    @Test
    fun backgroundManagerSessionExpirationRoutesSignedInAdminToLoginWithoutLoop() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        val remote = FakeNativeAuthRemote(clock)

        val vm = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(vm) { it is AuthScreenState.Login }
        vm.login("admin1", "SenhaForte#123")
        waitForState(vm) { it is AuthScreenState.Challenge }
        vm.authorize("ABCD-EFGH-IJKL-MNOP")
        waitForState(vm) { it is AuthScreenState.SignedIn }

        // Simulate remote session revocation encountered by another ViewModel's NativeSessionManager.
        remote.sessionRevokedOnServer = true
        val secondaryManager = NativeSessionManager(remote, store, clock::get)
        val err = org.junit.Assert.assertThrows(NativeAuthException::class.java) {
            secondaryManager.refreshIfNeeded(store.read()!!.accessToken)
        }
        assertTrue(err.isUnauthorized)

        val routedToLogin = waitForState(vm) { it is AuthScreenState.Login } as AuthScreenState.Login
        assertEquals("Sua sessão expirou. Entre novamente.", routedToLogin.error)
        assertNull(store.read())
    }

    @Test
    fun lostRefreshResponseAfterServerCommitRecoversIdempotentlyWithoutLoggingOut() {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = DiskBackedTestStore()
        var dropNextResponseAfterCommit = false
        var committedOldRefresh: String? = null
        var committedAttemptId: String? = null
        var committedNewSession: NativeSession? = null

        val remote = object : FakeNativeAuthRemote(clock) {
            override fun refresh(session: NativeSession): NativeSession {
                // Simulate backend idempotent recovery when the exact same (consumedToken, attemptId) retries.
                if (committedOldRefresh != null &&
                    session.refreshToken == committedOldRefresh &&
                    session.pendingRefreshAttemptId != null &&
                    session.pendingRefreshAttemptId == committedAttemptId &&
                    committedNewSession != null
                ) {
                    return committedNewSession!!
                }
                val rotated = super.refresh(session)
                if (dropNextResponseAfterCommit) {
                    dropNextResponseAfterCommit = false
                    committedOldRefresh = session.refreshToken
                    committedAttemptId = session.pendingRefreshAttemptId
                    committedNewSession = rotated
                    throw IOException("socket dropped after server committed rotation")
                }
                return rotated
            }
        }

        val firstLaunch = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        waitForState(firstLaunch) { it is AuthScreenState.Login }
        firstLaunch.login("usera", "SenhaForte#123")
        waitForState(firstLaunch) { it is AuthScreenState.SignedIn }

        // 2 hours later: access token expired, server commits R1->R2 then network drops the HTTP 200 body.
        clock.addAndGet(2 * 60 * 60_000L)
        dropNextResponseAfterCommit = true
        val reopened = AuthViewModel(app(), remote, store, clock::get, restoreRetryDelayMs = 0L)
        val restored = waitForState(reopened) { it is AuthScreenState.SignedIn } as AuthScreenState.SignedIn
        assertEquals("Usuario A", restored.name)
        assertEquals(committedNewSession!!.refreshToken, store.read()!!.refreshToken)
        assertNull(store.read()!!.pendingRefreshAttemptId)
    }
}

package work.notifique_me.nativeapp.auth

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.security.GeneralSecurityException

/** One shared manager lock protects vault state and network rotation. Run on IO dispatcher. */
internal class NativeSessionManager(
    private val api: SessionRemote,
    private val store: SessionStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun current(): NativeSession? = synchronized(LOCK) { store.read()?.takeUnless { it.logoutPending } }
    fun hasPendingLogout(): Boolean = synchronized(LOCK) { store.read()?.logoutPending == true }

    /**
     * Serializes local side effects against logout/revocation. The action must be short
     * and must never perform network I/O while holding the session lock.
     */
    fun runIfInstallationActive(installationId: String, action: () -> Unit): Boolean =
        synchronized(LOCK) {
            val current = store.read()?.takeUnless { it.logoutPending || it.installationRevoked }
                ?: return@synchronized false
            if (current.installationId != installationId) return@synchronized false
            action()
            true
        }

    fun bindInstallation(installationId: String) = synchronized(LOCK) {
        val canonical = java.util.UUID.fromString(installationId).toString()
        require(canonical == installationId)
        val current = store.read()?.takeUnless { it.logoutPending } ?: throw NativeAuthException(401, "Sessão ausente")
        check(!current.installationRevoked) { "Revoked installation requires a fresh authenticated session" }
        store.write(current.withInstallation(canonical, revoked = false))
    }

    fun clearInstallationBinding() = synchronized(LOCK) {
        val current = store.read()?.takeUnless { it.logoutPending } ?: throw NativeAuthException(401, "Sessão ausente")
        store.write(current.withInstallation(null, current.installationRevoked))
    }

    fun markInstallationRevoked() = synchronized(LOCK) {
        val current = store.read()?.takeUnless { it.logoutPending } ?: throw NativeAuthException(401, "Sessão ausente")
        store.write(current.withInstallation(null, revoked = true))
    }

    fun updateCachedProfile(userId: Long, name: String, role: String, email: String) = synchronized(LOCK) {
        val current = store.read()?.takeUnless { it.logoutPending } ?: return@synchronized
        val cleanName = name.take(254)
        val cleanEmail = email.take(254)
        if (current.cachedUserId == userId &&
            current.cachedName == cleanName &&
            current.cachedRole == role &&
            current.cachedEmail == cleanEmail
        ) {
            return@synchronized
        }
        store.write(current.withCachedProfile(userId, cleanName, role, cleanEmail))
    }

    fun save(session: NativeSession) = synchronized(LOCK) {
        require(!session.logoutPending)
        check(store.read() == null) { "Previous session must be closed first" }
        store.write(session)
    }

    /**
     * Clears a persisted session ONLY when the server definitively rejected the exact active
     * access token (e.g. second /me 401 after refresh). Never clears a pending-logout tombstone.
     */
    fun clearInvalidatedSession(rejectedAccessToken: String): Boolean = synchronized(LOCK) {
        val current = store.read() ?: return@synchronized false
        if (current.logoutPending || current.accessToken != rejectedAccessToken) return@synchronized false
        store.clear()
        notifySessionExpired()
        true
    }

    /**
     * If a request failed with 401, supply the token that failed; never force a second rotation.
     *
     * Before calling the server, a per-attempt 256-bit `pendingRefreshAttemptId` is persisted to
     * the encrypted vault alongside the current refresh token. If the HTTP response is lost after
     * the server committed rotation (mobile handoff, Doze, Render 502/504, process death), the
     * next retry presents the exact same `(refreshToken, clientRequestId)` pair so the backend
     * recovers the unconsumed replacement token idempotently instead of revoking the 30-day session.
     *
     * Transient transport/server failures (offline, Doze, 502/503/504, 429, 403) MUST preserve
     * the persisted session untouched so returning to the app never discards a valid 30-day session.
     */
    fun refreshIfNeeded(rejectedAccessToken: String? = null): NativeSession = synchronized(LOCK) {
        val current = store.read()?.takeUnless { it.logoutPending }
            ?: throw NativeAuthException(401, "Sessão ausente")
        val rejected = rejectedAccessToken != null && rejectedAccessToken == current.accessToken
        if (!rejected && current.accessExpiresAtMs - clock() > 60_000L) return@synchronized current
        val attemptId = current.pendingRefreshAttemptId ?: NativeSession.generateOpaqueToken()
        val inFlight = if (current.pendingRefreshAttemptId == attemptId) {
            current
        } else {
            current.withPendingRefreshAttempt(attemptId).also(store::write)
        }
        val rotated = try {
            val response = api.refresh(inFlight)
            // Installation and cached profile metadata are local, encrypted session state;
            // never let a remote refresh response reset them.
            if (response.installationId == current.installationId &&
                response.installationRevoked == current.installationRevoked &&
                response.pendingRefreshAttemptId == null &&
                response.cachedUserId == current.cachedUserId &&
                response.cachedName == current.cachedName &&
                response.cachedRole == current.cachedRole &&
                response.cachedEmail == current.cachedEmail
            ) response
            else NativeSession(
                response.accessToken,
                response.refreshToken,
                response.deviceToken,
                response.accessExpiresAtMs,
                response.logoutPending,
                current.installationId,
                current.installationRevoked,
                pendingRefreshAttemptId = null,
                cachedUserId = current.cachedUserId,
                cachedName = current.cachedName,
                cachedRole = current.cachedRole,
                cachedEmail = current.cachedEmail,
            )
        } catch (error: NativeAuthException) {
            if (error.isUnauthorized) {
                store.clear()
                notifySessionExpired()
            } else if ((error.isForbidden || error.isRateLimited) && current.pendingRefreshAttemptId == null) {
                // 403 and 429 are rejected by the server before consuming the refresh token.
                runCatching { store.write(current) }
            }
            throw error
        }
        try {
            require(!rotated.logoutPending && rotated.refreshToken != current.refreshToken &&
                rotated.deviceToken == current.deviceToken)
            store.write(rotated)
        } catch (error: Exception) {
            // The server already rotated and consumed `current`, but local persistence failed.
            // Mark the old credential for revocation; either token revokes the same parent session.
            val pending = pendingRevocation(current)
            try { store.write(pending) } catch (restoreError: Exception) {
                error.addSuppressed(restoreError)
                // Attempt remote revocation if the vault cannot retain a safe record.
                try { api.logout(current); store.clear() } catch (revokeError: Exception) {
                    error.addSuppressed(revokeError)
                }
            }
            throw error
        }
        rotated
    }

    /** Persist a non-admissible tombstone BEFORE attempting remote revocation.
     * On network failure it survives process death; callers can retry logout, never refresh.
     * If local Keystore/ciphertext is cryptographically unrecoverable (cannot decrypt the
     * refresh token at all), clear the broken local vault so the user is not bricked.
     */
    fun logout() = synchronized(LOCK) {
        val current = try {
            store.read()
        } catch (error: Exception) {
            if (error is IllegalStateException || error is GeneralSecurityException || error is IllegalArgumentException) {
                store.clear()
                return@synchronized
            }
            throw error
        } ?: return@synchronized
        val pending = if (current.logoutPending) current else pendingRevocation(current).also(store::write)
        try { api.logout(pending) }
        catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
        }
        store.clear()
    }

    private fun pendingRevocation(session: NativeSession) = NativeSession(
        session.accessToken, session.refreshToken, session.deviceToken, session.accessExpiresAtMs, true,
        session.installationId, session.installationRevoked, pendingRefreshAttemptId = null,
        cachedUserId = session.cachedUserId, cachedName = session.cachedName,
        cachedRole = session.cachedRole, cachedEmail = session.cachedEmail,
    )

    private fun NativeSession.withInstallation(id: String?, revoked: Boolean) = NativeSession(
        accessToken, refreshToken, deviceToken, accessExpiresAtMs, logoutPending, id, revoked, pendingRefreshAttemptId,
        cachedUserId, cachedName, cachedRole, cachedEmail,
    )

    private fun NativeSession.withPendingRefreshAttempt(attemptId: String?) = NativeSession(
        accessToken, refreshToken, deviceToken, accessExpiresAtMs, logoutPending, installationId, installationRevoked, attemptId,
        cachedUserId, cachedName, cachedRole, cachedEmail,
    )

    private fun NativeSession.withCachedProfile(userId: Long, name: String, role: String, email: String) = NativeSession(
        accessToken, refreshToken, deviceToken, accessExpiresAtMs, logoutPending, installationId, installationRevoked, pendingRefreshAttemptId,
        userId, name, role, email,
    )

    companion object {
        private val LOCK = Any()
        private val mutableSessionExpiredEvents = MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        val sessionExpiredEvents: SharedFlow<Unit> = mutableSessionExpiredEvents.asSharedFlow()

        private fun notifySessionExpired() {
            mutableSessionExpiredEvents.tryEmit(Unit)
        }
    }
}

package work.notifique_me.nativeapp.auth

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

    fun save(session: NativeSession) = synchronized(LOCK) {
        require(!session.logoutPending)
        check(store.read() == null) { "Previous session must be closed first" }
        store.write(session)
    }

    /** If a request failed with 401, supply the token that failed; never force a second rotation. */
    fun refreshIfNeeded(rejectedAccessToken: String? = null): NativeSession = synchronized(LOCK) {
        val current = store.read()?.takeUnless { it.logoutPending }
            ?: throw NativeAuthException(401, "Sessão ausente")
        val rejected = rejectedAccessToken != null && rejectedAccessToken == current.accessToken
        if (!rejected && current.accessExpiresAtMs - clock() > 60_000L) return@synchronized current
        // A single-use refresh may have committed even if its response was lost.
        // Persist the old credential for revocation BEFORE any network I/O.
        val pending = pendingRevocation(current)
        store.write(pending)
        val rotated = try {
            val response = api.refresh(current)
            // Installation metadata is local, encrypted session state; never let a remote
            // refresh response reset the revocation marker or installation binding.
            if (response.installationId == current.installationId &&
                response.installationRevoked == current.installationRevoked) response
            else NativeSession(response.accessToken, response.refreshToken, response.deviceToken,
                response.accessExpiresAtMs, response.logoutPending, current.installationId,
                current.installationRevoked)
        } catch (error: NativeAuthException) {
            when {
                error.isUnauthorized -> store.clear()
                // These responses are emitted before rotation, per server contract.
                error.isForbidden || error.isRateLimited -> store.write(current)
                // 503, malformed response, and other ambiguous failures stay non-admissible.
            }
            throw error
        }
        try {
            require(!rotated.logoutPending && rotated.refreshToken != current.refreshToken &&
                rotated.deviceToken == current.deviceToken)
            store.write(rotated)
        } catch (error: Exception) {
            // A failed persistence may have written the rotated token. Re-establish
            // the old revocation record; either token revokes the same parent session.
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
     */
    fun logout() = synchronized(LOCK) {
        val current = store.read() ?: return@synchronized
        val pending = if (current.logoutPending) current else pendingRevocation(current).also(store::write)
        try { api.logout(pending) }
        catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
        }
        store.clear()
    }

    private fun pendingRevocation(session: NativeSession) = NativeSession(
        session.accessToken, session.refreshToken, session.deviceToken, session.accessExpiresAtMs, true,
        session.installationId, session.installationRevoked,
    )

    private fun NativeSession.withInstallation(id: String?, revoked: Boolean) = NativeSession(
        accessToken, refreshToken, deviceToken, accessExpiresAtMs, logoutPending, id, revoked,
    )

    companion object { private val LOCK = Any() }
}

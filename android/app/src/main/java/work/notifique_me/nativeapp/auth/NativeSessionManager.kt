package work.notifique_me.nativeapp.auth

/** One shared manager lock protects vault state and network rotation. Run on IO dispatcher. */
internal class NativeSessionManager(
    private val api: SessionRemote,
    private val store: SessionStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun current(): NativeSession? = synchronized(LOCK) { store.read()?.takeUnless { it.logoutPending } }
    fun hasPendingLogout(): Boolean = synchronized(LOCK) { store.read()?.logoutPending == true }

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
        val rotated = try { api.refresh(current) }
        catch (error: NativeAuthException) {
            if (error.isUnauthorized) store.clear()
            // A 403 may mean temporary tenant suspension; do not discard revocation capability.
            throw error
        }
        try { store.write(rotated) }
        catch (error: Exception) {
            // Never allow a stale, consumed refresh token to be used as an active session.
            // Attempt revocation using the new token, then fail closed locally.
            try { api.logout(rotated) } catch (_: Exception) { }
            store.clear()
            throw error
        }
        rotated
    }

    /** Persist a non-admissible tombstone BEFORE attempting remote revocation.
     * On network failure it survives process death; callers can retry logout, never refresh.
     */
    fun logout() = synchronized(LOCK) {
        val current = store.read() ?: return@synchronized
        val pending = if (current.logoutPending) current else NativeSession(
            current.accessToken, current.refreshToken, current.deviceToken, current.accessExpiresAtMs, true,
        ).also(store::write)
        try { api.logout(pending) }
        catch (error: NativeAuthException) {
            if (!error.isUnauthorized) throw error
        }
        store.clear()
    }

    companion object { private val LOCK = Any() }
}

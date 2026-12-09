package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeAuthException
import work.notifique_me.nativeapp.auth.NativeInboxPage
import work.notifique_me.nativeapp.auth.NativeInboxRemote
import work.notifique_me.nativeapp.auth.NativeInboxItem
import java.util.Date
import work.notifique_me.nativeapp.auth.NativeSession
import work.notifique_me.nativeapp.auth.SessionRemote
import work.notifique_me.nativeapp.auth.SessionStore
import java.io.IOException

class NativeInboxSyncRunnerTest {
    private val installation = "123e4567-e89b-12d3-a456-426614174000"
    private fun session(access: String = "access.old", refresh: String = "A".repeat(43),
        expiresAt: Long = System.currentTimeMillis() + 600_000, installationId: String? = installation) =
        NativeSession(access, refresh, null, expiresAt, installationId = installationId)

    private class MemoryProgress(var value: NativeInboxProgressState = NativeInboxProgressState(true, 0L)) : NativeInboxProgressStore {
        override fun read(installationId: String) = value
        override fun write(installationId: String, state: NativeInboxProgressState) { value = state }
    }

    private fun page(ids: List<Long>, next: Long?): NativeInboxPage = NativeInboxPage(
        items = ids.map { id -> NativeInboxItem(id, id + 1000, "title", "content", null, "normal", Date(0), false, null) },
        unreadCount = ids.size,
        nextBeforeDeliveryId = next,
    )

    private class MemoryStore(var value: NativeSession?) : SessionStore {
        override fun read() = value
        override fun write(session: NativeSession) { value = session }
        override fun clear() { value = null }
    }

    private class FakeRemote(var refreshed: NativeSession? = null, var refreshFailure: Exception? = null) :
        SessionRemote, NativeInboxRemote {
        var refreshCalls = 0
        var inboxCalls = 0
        var inboxFailure: Exception? = null
        var beforeInbox: (() -> Unit)? = null
        val inboxFailuresByCursor = mutableMapOf<Long?, Exception>()
        val inboxSessions = mutableListOf<NativeSession>()
        val cursors = mutableListOf<Long?>()
        var pages = ArrayDeque<NativeInboxPage>()
        override fun refresh(session: NativeSession): NativeSession {
            refreshCalls++
            refreshFailure?.let { throw it }
            return refreshed ?: error("Unexpected refresh")
        }
        override fun logout(session: NativeSession) = Unit
        override fun inbox(session: NativeSession): NativeInboxPage = inbox(session, 50, null)
        override fun inbox(session: NativeSession, limit: Int, beforeDeliveryId: Long?): NativeInboxPage {
            inboxCalls++
            inboxSessions += session
            cursors += beforeDeliveryId
            inboxFailuresByCursor.remove(beforeDeliveryId)?.let { throw it }
            inboxFailure?.let { failure -> inboxFailure = null; throw failure }
            beforeInbox?.invoke()
            return if (pages.isNotEmpty()) pages.removeFirst() else NativeInboxPage(emptyList(), 0, null)
        }
    }

    private fun run(store: MemoryStore, remote: FakeRemote) =
        NativeInboxSyncRunner.run("https://api.example.test", store, remote, remote, MemoryProgress())

    @Test fun missingSessionDoesNotContactApi() {
        val remote = FakeRemote()
        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(MemoryStore(null), remote))
        assertEquals(0, remote.refreshCalls)
        assertEquals(0, remote.inboxCalls)
    }

    @Test fun missingInstallationBindingDoesNotContactApi() {
        val remote = FakeRemote()
        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(MemoryStore(session(installationId = null)), remote))
        assertEquals(0, remote.refreshCalls)
        assertEquals(0, remote.inboxCalls)
    }

    @Test fun validSessionFetchesAuthenticatedInboxOnce() {
        val current = session()
        val remote = FakeRemote()
        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(MemoryStore(current), remote))
        assertEquals(1, remote.inboxCalls)
        assertEquals(current.accessToken, remote.inboxSessions.single().accessToken)
        assertEquals(0, remote.refreshCalls)
    }

    @Test fun backgroundSyncPaginatesAuthenticatedPagesInCursorOrder() {
        val remote = FakeRemote().apply {
            pages = ArrayDeque(listOf(
                page(listOf(300L, 299L), 250L),
                page(listOf(250L, 249L), 200L),
                page(listOf(200L, 199L), null),
            ))
        }
        var consumed = 0
        val outcome = NativeInboxSyncRunner.run("https://api.example.test", MemoryStore(session()), remote, remote, MemoryProgress()) { consumed++ }
        assertEquals(NativeInboxSyncOutcome.SUCCESS, outcome)
        assertEquals(3, consumed)
        assertEquals(listOf(null, 250L, 200L), remote.cursors)
        assertEquals(3, remote.inboxCalls)
    }

    @Test fun firstSyncEstablishesBaselineWithoutPostingHistoricalItems() {
        val remote = FakeRemote().apply { pages = ArrayDeque(listOf(page(listOf(900L, 899L), 850L))) }
        val progress = MemoryProgress(NativeInboxProgressState())
        var consumed = 0
        val outcome = NativeInboxSyncRunner.run(
            "https://api.example.test", MemoryStore(session()), remote, remote, progress,
        ) { consumed++ }
        assertEquals(NativeInboxSyncOutcome.SUCCESS, outcome)
        assertEquals(0, consumed)
        assertEquals(NativeInboxProgressState(initialized = true, watermark = 900L), progress.value)
    }

    @Test fun backlogBeyondTenPagesResumesWithoutLosingCursorProgress() {
        val pages = (0 until 11).map { index ->
            val id = 100L - index
            page(listOf(id), if (index == 10) null else id - 1L)
        }
        val remote = FakeRemote().apply { this.pages = ArrayDeque(pages) }
        val progress = MemoryProgress()
        var consumed = 0
        val first = NativeInboxSyncRunner.run(
            "https://api.example.test", MemoryStore(session()), remote, remote, progress,
        ) { consumed++ }
        assertEquals(NativeInboxSyncOutcome.RETRY, first)
        assertEquals(10, consumed)
        assertEquals(90L, progress.value.beforeDeliveryId)
        assertTrue(progress.value.scanActive)

        val second = NativeInboxSyncRunner.run(
            "https://api.example.test", MemoryStore(session()), remote, remote, progress,
        ) { consumed++ }
        assertEquals(NativeInboxSyncOutcome.SUCCESS, second)
        assertEquals(11, consumed)
        assertEquals(100L, progress.value.watermark)
        assertEquals(false, progress.value.scanActive)
    }

    @Test fun pageReturnedAfterLogoutDoesNotReachNotificationConsumer() {
        val store = MemoryStore(session())
        val remote = FakeRemote().apply {
            // Simulate logout persisting its tombstone while the Inbox HTTP request is in flight.
            beforeInbox = {
                val active = session()
                store.write(
                    NativeSession(
                        active.accessToken,
                        active.refreshToken,
                        active.deviceToken,
                        active.accessExpiresAtMs,
                        logoutPending = true,
                        installationId = active.installationId,
                        installationRevoked = active.installationRevoked,
                    ),
                )
            }
        }
        var consumed = 0
        val outcome = NativeInboxSyncRunner.run(
            "https://api.example.test", store, remote, remote, MemoryProgress(),
        ) { consumed++ }

        assertEquals(NativeInboxSyncOutcome.SUCCESS, outcome)
        assertEquals(0, consumed)
        assertEquals(1, remote.inboxCalls)
    }

    @Test fun authenticatedInboxPageIsPassedToNotificationConsumerOnce() {
        val remote = FakeRemote().apply { pages = ArrayDeque(listOf(page(listOf(42L), null))) }
        var consumed = 0
        val outcome = NativeInboxSyncRunner.run(
            "https://api.example.test",
            MemoryStore(session()),
            remote,
            remote,
            MemoryProgress(),
        ) { page ->
            consumed++
            assertEquals(1, page.items.size)
        }
        assertEquals(NativeInboxSyncOutcome.SUCCESS, outcome)
        assertEquals(1, consumed)
    }

    @Test fun expiredSessionRefreshesBeforeInboxRequest() {
        val old = session(expiresAt = 1L)
        val rotated = session("access.new", "B".repeat(42) + "A")
        val remote = FakeRemote(refreshed = rotated)
        val store = MemoryStore(old)
        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(store, remote))
        assertEquals(1, remote.refreshCalls)
        assertEquals(1, remote.inboxCalls)
        assertEquals("access.new", remote.inboxSessions.single().accessToken)
        assertEquals("B".repeat(42) + "A", store.value!!.refreshToken)
        assertEquals(installation, store.value!!.installationId)
    }

    @Test fun inboxUnauthorizedRotatesSessionAndRetriesOnlyOnce() {
        val old = session()
        val rotated = session("access.new", "B".repeat(42) + "A")
        val remote = FakeRemote(refreshed = rotated).apply {
            inboxFailure = NativeAuthException(401, "unauthorized")
        }
        val store = MemoryStore(old)
        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(store, remote))
        assertEquals(1, remote.refreshCalls)
        assertEquals(2, remote.inboxCalls)
        assertEquals(listOf("access.old", "access.new"), remote.inboxSessions.map { it.accessToken })
        assertEquals("B".repeat(42) + "A", store.value!!.refreshToken)
    }

    @Test fun laterPageUnauthorizedRotatesSessionAndRetriesSameCursorOnce() {
        val old = session()
        val rotated = session("access.new", "B".repeat(42) + "A")
        val remote = FakeRemote(refreshed = rotated).apply {
            pages = ArrayDeque(listOf(
                page(listOf(300L, 299L), 100L),
                page(listOf(100L, 99L), null),
            ))
            inboxFailuresByCursor[100L] = NativeAuthException(401, "unauthorized")
        }
        val store = MemoryStore(old)

        assertEquals(NativeInboxSyncOutcome.SUCCESS, run(store, remote))
        assertEquals(1, remote.refreshCalls)
        assertEquals(listOf(null, 100L, 100L), remote.cursors)
        assertEquals(listOf("access.old", "access.old", "access.new"), remote.inboxSessions.map { it.accessToken })
        assertEquals("B".repeat(42) + "A", store.value!!.refreshToken)
    }

    @Test fun unauthorizedRefreshClearsInvalidSessionAndDoesNotRequestInbox() {
        val remote = FakeRemote(refreshFailure = NativeAuthException(401, "unauthorized"))
        val store = MemoryStore(session(expiresAt = 1L))
        assertEquals(NativeInboxSyncOutcome.FAILURE, run(store, remote))
        assertNull(store.value)
        assertEquals(0, remote.inboxCalls)
    }

    @Test fun transientTransportAndServerErrorsRetry() {
        val offline = FakeRemote().apply { inboxFailure = IOException("offline") }
        assertEquals(NativeInboxSyncOutcome.RETRY, run(MemoryStore(session()), offline))
        val unavailable = FakeRemote().apply { inboxFailure = NativeAuthException(503, "unavailable") }
        assertEquals(NativeInboxSyncOutcome.RETRY, run(MemoryStore(session()), unavailable))
    }

    @Test fun permanentAuthorizationAndClientErrorsDoNotRetry() {
        for (status in listOf(400, 403, 404)) {
            val remote = FakeRemote().apply { inboxFailure = NativeAuthException(status, "rejected") }
            assertEquals(NativeInboxSyncOutcome.FAILURE, run(MemoryStore(session()), remote))
        }
    }

    @Test fun notificationDispatchFailureKeepsCurrentPageForRetry() {
        val remote = FakeRemote().apply { pages = ArrayDeque(listOf(page(listOf(42L), null))) }
        val progress = MemoryProgress()
        val outcome = NativeInboxSyncRunner.run(
            "https://api.example.test",
            MemoryStore(session()),
            remote,
            remote,
            progress,
        ) { throw IOException("notification service unavailable") }

        assertEquals(NativeInboxSyncOutcome.RETRY, outcome)
        assertTrue(progress.value.scanActive)
        assertEquals(0L, progress.value.watermark)
        assertNull(progress.value.beforeDeliveryId)
    }

    @Test fun enteringForegroundMidPageDoesNotAdvanceNotificationWatermark() {
        val remote = FakeRemote().apply { pages = ArrayDeque(listOf(page(listOf(42L), null))) }
        val progress = MemoryProgress()
        var foreground = false
        var dispatched = 0
        val first = NativeInboxSyncRunner.run(
            "https://api.example.test",
            MemoryStore(session()),
            remote,
            remote,
            progress,
            shouldDefer = { foreground },
        ) {
            dispatched++
            foreground = true
        }

        assertEquals(NativeInboxSyncOutcome.RETRY, first)
        assertEquals(1, dispatched)
        assertTrue(progress.value.scanActive)
        assertEquals(0L, progress.value.watermark)
        assertNull(progress.value.beforeDeliveryId)

        foreground = false
        val second = NativeInboxSyncRunner.run(
            "https://api.example.test",
            MemoryStore(session()),
            remote,
            remote,
            progress,
            shouldDefer = { foreground },
        ) { dispatched++ }

        assertEquals(NativeInboxSyncOutcome.SUCCESS, second)
        assertEquals(1, dispatched)
        assertEquals(42L, progress.value.watermark)
        assertEquals(false, progress.value.scanActive)
    }

    @Test fun emptyApiOriginIsNoOpEvenWithoutSession() {
        val remote = FakeRemote()
        assertEquals(NativeInboxSyncOutcome.SUCCESS,
            NativeInboxSyncRunner.run("", MemoryStore(null), remote, remote))
        assertEquals(0, remote.inboxCalls)
        assertEquals(0, remote.refreshCalls)
    }
}

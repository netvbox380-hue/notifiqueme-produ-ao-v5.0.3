package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class NativeInboxSyncCoordinatorTest {
    @Test fun concurrentReconciliationDoesNotEnterSharedCursorRunner() {
        val executor = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val first = executor.submit<NativeInboxSyncOutcome> {
                NativeInboxSyncCoordinator.run {
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                    NativeInboxSyncOutcome.SUCCESS
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            val contended = NativeInboxSyncCoordinator.run {
                throw AssertionError("Contending reconciliation must not execute")
            }
            assertEquals(NativeInboxSyncOutcome.RETRY, contended)

            release.countDown()
            assertEquals(NativeInboxSyncOutcome.SUCCESS, first.get(5, TimeUnit.SECONDS))
            assertEquals(NativeInboxSyncOutcome.SUCCESS, NativeInboxSyncCoordinator.run {
                NativeInboxSyncOutcome.SUCCESS
            })
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun foregroundRequestWaitsForBackgroundReconciliationAndRunsExclusively() {
        val executor = Executors.newFixedThreadPool(2)
        val backgroundEntered = CountDownLatch(1)
        val releaseBackground = CountDownLatch(1)
        val foregroundEntered = CountDownLatch(1)
        val backgroundActive = AtomicBoolean(false)
        val overlap = AtomicBoolean(false)
        try {
            val background = executor.submit<NativeInboxSyncOutcome> {
                NativeInboxSyncCoordinator.run {
                    backgroundActive.set(true)
                    backgroundEntered.countDown()
                    try {
                        assertTrue(releaseBackground.await(5, TimeUnit.SECONDS))
                    } finally {
                        backgroundActive.set(false)
                    }
                    NativeInboxSyncOutcome.SUCCESS
                }
            }
            assertTrue(backgroundEntered.await(5, TimeUnit.SECONDS))

            val foreground = executor.submit<String> {
                NativeInboxSyncCoordinator.runForeground {
                    if (backgroundActive.get()) overlap.set(true)
                    foregroundEntered.countDown()
                    "foreground-complete"
                }
            }
            assertEquals(false, foregroundEntered.await(150, TimeUnit.MILLISECONDS))
            releaseBackground.countDown()
            assertEquals(NativeInboxSyncOutcome.SUCCESS, background.get(5, TimeUnit.SECONDS))
            assertEquals("foreground-complete", foreground.get(5, TimeUnit.SECONDS))
            assertTrue(foregroundEntered.count == 0L)
            assertEquals(false, overlap.get())
        } finally {
            releaseBackground.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun foregroundLockIsReleasedWhenActionThrows() {
        try {
            NativeInboxSyncCoordinator.runForeground { throw IllegalStateException("expected") }
        } catch (_: IllegalStateException) {
            // Expected; the next operation must still acquire the lock.
        }
        assertEquals("recovered", NativeInboxSyncCoordinator.runForeground { "recovered" })
    }

    @Test fun foregroundProcessDefersBackgroundInboxReconciliation() {
        assertTrue(NativeInboxSyncExecutionPolicy.shouldDefer(isProcessForeground = true))
    }

    @Test fun stoppedProcessAllowsBackgroundInboxReconciliation() {
        assertEquals(false, NativeInboxSyncExecutionPolicy.shouldDefer(isProcessForeground = false))
    }
}

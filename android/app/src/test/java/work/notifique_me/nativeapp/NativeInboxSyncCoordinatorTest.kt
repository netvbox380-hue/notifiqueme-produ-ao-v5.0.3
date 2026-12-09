package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    @Test fun foregroundProcessDefersBackgroundInboxReconciliation() {
        assertTrue(NativeInboxSyncExecutionPolicy.shouldDefer(isProcessForeground = true))
    }

    @Test fun stoppedProcessAllowsBackgroundInboxReconciliation() {
        assertEquals(false, NativeInboxSyncExecutionPolicy.shouldDefer(isProcessForeground = false))
    }

}

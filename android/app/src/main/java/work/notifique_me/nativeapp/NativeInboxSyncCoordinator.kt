package work.notifique_me.nativeapp

import java.util.concurrent.locks.ReentrantLock

/**
 * Serializes foreground Inbox requests with FCM-triggered and periodic reconciliation.
 * Background work is non-blocking and retries on contention; foreground requests wait
 * interruptibly so the visible Inbox never races the shared session/cursor runner.
 */
internal object NativeInboxSyncCoordinator {
    private val lock = ReentrantLock()

    fun run(action: () -> NativeInboxSyncOutcome): NativeInboxSyncOutcome {
        if (!lock.tryLock()) return NativeInboxSyncOutcome.RETRY
        return try {
            action()
        } finally {
            lock.unlock()
        }
    }

    fun <T> runForeground(action: () -> T): T {
        lock.lockInterruptibly()
        return try {
            action()
        } finally {
            lock.unlock()
        }
    }
}

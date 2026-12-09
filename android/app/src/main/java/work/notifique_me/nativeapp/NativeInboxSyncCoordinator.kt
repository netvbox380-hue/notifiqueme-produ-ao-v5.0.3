package work.notifique_me.nativeapp

import java.util.concurrent.locks.ReentrantLock

/**
 * Serializes FCM-triggered one-time work and periodic recovery in this app process.
 * Contention never reads or advances the shared cursor: WorkManager retries later.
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
}

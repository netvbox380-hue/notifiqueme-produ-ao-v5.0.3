package work.notifique_me.nativeapp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeInboxLiveEventsTest {
    @Test fun foregroundObserverReceivesEveryInboxWakeup() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var refreshCount = 0
        val observer = observeNativeInboxChanges(scope) { refreshCount++ }
        try {
            NativeInboxLiveEvents.emitInboxChanged()
            NativeInboxLiveEvents.emitInboxChanged()
            assertEquals(2, refreshCount)
        } finally {
            observer.cancel()
            scope.cancel()
        }
    }
}

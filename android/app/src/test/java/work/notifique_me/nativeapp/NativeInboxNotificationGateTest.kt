package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInboxNotificationGateTest {
    private class MemoryLedger : NativeInboxNotificationLedger {
        val posted = mutableSetOf<Long>()
        override fun hasPosted(deliveryId: Long) = deliveryId in posted
        override fun markPosted(deliveryId: Long) { posted += deliveryId }
    }

    @Test fun sameDeliveryIsPostedOnlyOnceAcrossGateInstances() {
        val ledger = MemoryLedger()
        var notifications = 0
        assertTrue(NativeInboxNotificationGate(ledger).postIfNew(42) { notifications++ })
        assertFalse(NativeInboxNotificationGate(ledger).postIfNew(42) { notifications++ })
        assertEquals(1, notifications)
    }

    @Test fun distinctDeliveriesAreNotCollapsed() {
        val ledger = MemoryLedger()
        var notifications = 0
        val gate = NativeInboxNotificationGate(ledger)
        assertTrue(gate.postIfNew(42) { notifications++ })
        assertTrue(gate.postIfNew(43) { notifications++ })
        assertEquals(2, notifications)
    }

    @Test fun failedPostIsNotMarkedAndCanBeRetried() {
        val ledger = MemoryLedger()
        val gate = NativeInboxNotificationGate(ledger)
        assertEquals(false, runCatching {
            gate.postIfNew(42) { throw IllegalStateException("notification manager unavailable") }
        }.isSuccess)
        assertFalse(ledger.hasPosted(42))
        assertTrue(gate.postIfNew(42) { })
        assertTrue(ledger.hasPosted(42))
    }

    @Test fun invalidDeliveryIdsAreRejected() {
        val gate = NativeInboxNotificationGate(MemoryLedger())
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            gate.postIfNew(0) { }
        }
    }
}

package work.notifique_me.nativeapp.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInboxReadQueueTest {
    @Test fun deduplicatesQueuedAndActiveIdsAndPreservesOrder() {
        val queue = NativeInboxReadQueue()

        assertFalse(queue.enqueue(0))
        assertTrue(queue.enqueue(41))
        assertTrue(queue.enqueue(42))
        assertFalse(queue.enqueue(41))
        assertEquals(41L, queue.takeNext())
        assertFalse(queue.enqueue(41))
        assertNull(queue.takeNext())

        queue.complete(42)
        assertNull(queue.takeNext())
        queue.complete(41)
        assertEquals(42L, queue.takeNext())
        queue.complete(42)
        assertNull(queue.takeNext())
    }

    @Test fun clearDropsQueuedAndActiveIds() {
        val queue = NativeInboxReadQueue()
        queue.enqueue(41)
        queue.enqueue(42)
        assertEquals(41L, queue.takeNext())

        queue.clear()

        assertNull(queue.takeNext())
        assertTrue(queue.enqueue(41))
    }
}

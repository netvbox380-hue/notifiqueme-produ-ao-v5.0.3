package work.notifique_me.nativeapp.auth

/** Keeps one mark-read request in flight and deduplicates queued delivery IDs. */
internal class NativeInboxReadQueue {
    private val queuedIds = LinkedHashSet<Long>()
    private var activeId: Long? = null

    fun enqueue(deliveryId: Long): Boolean {
        if (deliveryId <= 0 || deliveryId == activeId) return false
        return queuedIds.add(deliveryId)
    }

    fun takeNext(): Long? {
        if (activeId != null) return null
        val next = queuedIds.firstOrNull() ?: return null
        queuedIds.remove(next)
        activeId = next
        return next
    }

    fun complete(deliveryId: Long) {
        if (activeId == deliveryId) activeId = null
    }

    fun clear() {
        queuedIds.clear()
        activeId = null
    }
}

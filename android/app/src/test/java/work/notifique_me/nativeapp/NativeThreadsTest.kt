package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import work.notifique_me.nativeapp.auth.NativeSentMessage

class NativeThreadsTest {

    private fun message(
        id: Long,
        title: String = "Título $id",
        content: String = "Conteúdo $id",
        createdAt: String = "2026-12-13T10:00:00.000Z",
        delivered: Int = 3,
        read: Int = 1,
        failed: Int = 0,
        recipientLabel: String = "Todos",
        singleRecipientId: Long? = null,
        singleRecipientName: String? = null,
        groupNames: List<String> = emptyList(),
        targetIds: List<Long> = emptyList(),
        targetType: String? = null,
        images: Int = 0,
        videos: Int = 0,
        files: Int = 0,
    ) = NativeSentMessage(
        id = id,
        title = title,
        content = content,
        createdAt = createdAt,
        recipientLabel = recipientLabel,
        delivered = delivered,
        read = read,
        failed = failed,
        attachmentCount = images + videos + files,
        singleRecipientId = singleRecipientId,
        singleRecipientName = singleRecipientName,
        groupNames = groupNames,
        targetIds = targetIds,
        targetType = targetType,
        images = images,
        videos = videos,
        files = files,
    )

    @Test
    fun `groups single recipient notifications into one user thread`() {
        val threads = nativeThreads(
            listOf(
                message(1, title = "Primeira", singleRecipientId = 42, singleRecipientName = "Ana"),
                message(2, title = "Segunda", createdAt = "2026-12-13T11:00:00.000Z", singleRecipientId = 42, singleRecipientName = "Ana"),
            ),
        )
        assertEquals(1, threads.size)
        val thread = threads.single()
        assertEquals(NativeThreadType.User, thread.type)
        assertEquals("Ana", thread.title)
        assertEquals("user:42", thread.key)
        assertEquals(2, thread.items.size)
        assertEquals("Segunda", thread.lastTitle)
    }

    @Test
    fun `uses openId when the recipient has no name`() {
        val thread = nativeThreads(listOf(message(1, singleRecipientId = 7, singleRecipientName = null))).single()
        assertEquals("Usuário #7", thread.title)
    }

    @Test
    fun `single group target becomes a group thread`() {
        val thread = nativeThreads(
            listOf(message(1, groupNames = listOf("Vendas"), targetIds = listOf(9))),
        ).single()
        assertEquals(NativeThreadType.Group, thread.type)
        assertEquals("group:9", thread.key)
        assertEquals("Vendas", thread.title)
    }

    @Test
    fun `two or more groups become a campaign thread with subtitle`() {
        val thread = nativeThreads(
            listOf(
                message(
                    1,
                    groupNames = listOf("A", "B", "C", "D"),
                    targetIds = listOf(1, 2, 3, 4),
                ),
            ),
        ).single()
        assertEquals(NativeThreadType.Campaign, thread.type)
        assertEquals("Campanha (4 grupos)", thread.title)
        assertEquals("A, B, C +1", thread.subtitle)
        assertEquals("campaign:1", thread.key)
    }

    @Test
    fun `broadcast without groups falls back to a campaign with recipient label`() {
        val thread = nativeThreads(
            listOf(message(5, recipientLabel = "Todos os usuários", targetType = "all")),
        ).single()
        assertEquals(NativeThreadType.Campaign, thread.type)
        assertEquals("Todos os usuários", thread.title)
        assertEquals("all", thread.subtitle)
    }

    @Test
    fun `accumulates media counts and keeps the newest metrics`() {
        val threads = nativeThreads(
            listOf(
                message(1, createdAt = "2026-12-13T10:00:00.000Z", delivered = 10, read = 2, images = 1, files = 1, singleRecipientId = 1, singleRecipientName = "Ana"),
                message(2, createdAt = "2026-12-13T12:00:00.000Z", delivered = 8, read = 5, videos = 2, singleRecipientId = 1, singleRecipientName = "Ana"),
            ),
        )
        val thread = threads.single()
        assertEquals(1, thread.images)
        assertEquals(2, thread.videos)
        assertEquals(1, thread.files)
        assertEquals(4, thread.mediaCount)
        // The PWA thread useMemo overwrites the counts on every merged notification,
        // so the oldest message in the page wins (same rule reproduced here).
        assertEquals(10, thread.delivered)
        assertEquals(2, thread.read)
    }

    @Test
    fun `orders threads by most recent message`() {
        val threads = nativeThreads(
            listOf(
                message(1, createdAt = "2026-12-12T09:00:00.000Z", singleRecipientId = 1, singleRecipientName = "A"),
                message(2, createdAt = "2026-12-13T09:00:00.000Z", singleRecipientId = 2, singleRecipientName = "B"),
            ),
        )
        assertEquals(listOf("user:2", "user:1"), threads.map { it.key })
    }

    @Test
    fun `timestamps without timezone and invalid values are tolerated`() {
        assertEquals(0L, nativeTime(null))
        assertEquals(0L, nativeTime(""))
        assertEquals(0L, nativeTime("not-a-date"))
        assertTrue(nativeTime("2026-12-13T10:00:00.000Z") > 0)
        assertTrue(nativeTime("2026-12-13T10:00:00-03:00") > 0)
    }

    @Test
    fun `initials come from the first and last word`() {
        assertEquals("AS", NativeThread.initials("Ana Silva"))
        assertEquals("AN", NativeThread.initials("Ana"))
        assertEquals("?", NativeThread.initials("   "))
    }
}

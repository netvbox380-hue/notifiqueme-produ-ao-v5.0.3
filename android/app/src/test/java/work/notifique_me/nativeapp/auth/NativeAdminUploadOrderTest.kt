package work.notifique_me.nativeapp.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAdminUploadOrderTest {

    private fun attachment(id: Long, name: String): NativeAdminAttachment = NativeAdminAttachment(
        fileId = id,
        fileKey = "uploads/1/4/$id-$name",
        filename = name,
        mimeType = "image/jpeg",
        fileSize = 1024L,
    )

    @Test
    fun outOfOrderParallelCompletionsPreserveSelectionOrder() {
        val order = mutableMapOf<Long, Long>()
        var list = emptyList<NativeAdminAttachment>()

        // Simula 3 fotos selecionadas [foto1 (seq=1), foto2 (seq=2), foto3 (seq=3)]
        // terminando fora de ordem: foto2, depois foto3, depois foto1.
        list = NativeAdminViewModel.mergeOrderedAttachment(list, attachment(20, "foto2.jpg"), null, 2L, order)
        list = NativeAdminViewModel.mergeOrderedAttachment(list, attachment(30, "foto3.jpg"), null, 3L, order)
        list = NativeAdminViewModel.mergeOrderedAttachment(list, attachment(10, "foto1.jpg"), null, 1L, order)

        assertEquals(listOf(10L, 20L, 30L), list.map { it.fileId })
        assertEquals(listOf("foto1.jpg", "foto2.jpg", "foto3.jpg"), list.map { it.filename })
    }

    @Test
    fun existingAttachmentsWithoutSequenceRemainBeforeNewParallelBatch() {
        val order = mutableMapOf<Long, Long>()
        var list = listOf(attachment(1, "figurinha.png"))

        list = NativeAdminViewModel.mergeOrderedAttachment(list, attachment(22, "b.jpg"), null, 2L, order)
        list = NativeAdminViewModel.mergeOrderedAttachment(list, attachment(21, "a.jpg"), null, 1L, order)

        assertEquals(listOf(1L, 21L, 22L), list.map { it.fileId })
    }

    @Test
    fun replaceAttachmentUpdatesInPlaceAndKeepsOriginalOrder() {
        val order = mutableMapOf(10L to 1L, 20L to 2L, 30L to 3L)
        val initial = listOf(attachment(10, "a.jpg"), attachment(20, "b.jpg"), attachment(30, "c.jpg"))

        val updated = NativeAdminViewModel.mergeOrderedAttachment(
            existing = initial,
            uploaded = attachment(99, "b-edited.png"),
            replaceFileId = 20L,
            sequence = 4L,
            orderByFileId = order,
        )

        assertEquals(listOf(10L, 99L, 30L), updated.map { it.fileId })
        assertTrue(updated[1].isEdited)
        assertEquals(20L, updated[1].originalFileId)
        assertEquals(2L, order[99L])
    }
}

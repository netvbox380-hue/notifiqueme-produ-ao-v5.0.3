package work.notifique_me.nativeapp.auth

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAdminPayloadTest {
    @Test
    fun textOnlyNotificationOmitsImageUrlInsteadOfSendingNull() {
        val payload = NativeAdminViewModel.buildSendNotificationPayload(
            tenantId = null,
            title = "Aviso de manutenção",
            content = "Sistema em operação normal.",
            priority = "normal",
            targetType = "all",
            targetIds = JSONArray(),
            feedbackSegment = "generic",
            attachmentKeys = JSONArray(),
            firstAttachmentKey = null,
        )
        assertFalse("imageUrl must be omitted for text-only messages", payload.has("imageUrl"))
        assertFalse("tenantId must be omitted for tenant admin", payload.has("tenantId"))
        assertEquals("users", payload.getString("audience"))
        assertEquals("normal", payload.getString("priority"))
    }

    @Test
    fun attachmentNotificationIncludesImageUrlAndAttachmentKeys() {
        val key = "uploads/10/5/banner.png"
        val payload = NativeAdminViewModel.buildSendNotificationPayload(
            tenantId = 10L,
            title = "Promoção",
            content = "Veja a imagem anexa.",
            priority = "urgent",
            targetType = "users",
            targetIds = JSONArray().put(42L),
            feedbackSegment = "loja",
            attachmentKeys = JSONArray().put(key),
            firstAttachmentKey = key,
        )
        assertTrue(payload.has("imageUrl"))
        assertEquals(key, payload.getString("imageUrl"))
        assertEquals(10L, payload.getLong("tenantId"))
        assertEquals("admins", payload.getString("audience"))
        assertEquals("urgent", payload.getString("priority"))
    }
}

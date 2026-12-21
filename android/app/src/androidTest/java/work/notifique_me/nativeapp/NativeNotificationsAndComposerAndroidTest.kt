package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class NativeNotificationsAndComposerAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    private fun saveScreenshot(fileName: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val outFile = File(dir, fileName)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        FileOutputStream(outFile).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        bitmap.recycle()
    }

    private fun samplePngBytes(w: Int = 160, h: Int = 120): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val c = when {
                (x / 20 + y / 20) % 2 == 0 -> Color.rgb(220, 38, 38)
                else -> Color.rgb(30, 41, 59)
            }
            bmp.setPixel(x, y, c)
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun composerRecipientPickerAutoCollapsesPreservesMultiSelectAndSupportsAllOnDevice() {
        val users = listOf(
            NativeAdminUser(11L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(12L, "Nubia Santos", "nubia", "nubia@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(13L, "Gabriel Silva", "gabriel", "gabriel@test.com", null, emptyList(), 100, 1, 1, 0),
        )
        var capturedTitle: String? = null
        var capturedContent: String? = null
        var capturedType: String? = null
        var capturedIds: Set<Long>? = null

        compose.setContent {
            NotifiqueMePwaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData(users = users)),
                        onRefresh = {},
                        onSend = { title, body, targetType, ids, _, _, _ ->
                            capturedTitle = title
                            capturedContent = body
                            capturedType = targetType
                            capturedIds = ids
                        },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                    )
                }
            }
        }

        assertEquals(0, compose.onAllNodesWithText("Título").fetchSemanticsNodes().size)

        // Open users picker -> tap Caio -> list auto-collapses and chip remains visible.
        compose.onNodeWithText("Usuários").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-row-11").performScrollTo().performClick()
        compose.onAllNodesWithTag("composer-recipient-picker-list").assertCountEquals(0)
        compose.onNodeWithTag("composer-recipient-picker-chip-11").performScrollTo().assertIsDisplayed()

        // Reopen picker -> previous selection preserved -> pick Nubia -> both chips visible & collapsed.
        compose.onNodeWithTag("composer-recipient-picker-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-row-12").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-list").assertDoesNotExist()
        compose.onNodeWithTag("composer-recipient-picker-chip-11").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-recipient-picker-chip-12").performScrollTo().assertIsDisplayed()

        // Send to those 2 selected users.
        compose.onNodeWithText("Mensagem").performScrollTo().performTextInput("Corpo da mensagem\nSegunda linha")
        compose.onNodeWithText("Enviar mensagem").performScrollTo().performClick()
        compose.onNodeWithText("Enviar").performClick()

        compose.runOnIdle {
            assertEquals("Corpo da mensagem", capturedTitle)
            assertEquals("Corpo da mensagem\nSegunda linha", capturedContent)
            assertEquals("users", capturedType)
            assertEquals(setOf(11L, 12L), capturedIds)
        }
    }

    @Test
    fun messengerLayoutMatchesPwaDarkThemeWithStickyBarAndAttachmentsOnDevice() {
        val users = listOf(
            NativeAdminUser(11L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(12L, "Nubia Santos", "nubia", "nubia@test.com", null, emptyList(), 100, 1, 1, 0),
            NativeAdminUser(13L, "Gabriel Silva", "gabriel", "gabriel@test.com", null, emptyList(), 100, 1, 1, 0),
        )
        val imgBytes = samplePngBytes()
        val attachments = listOf(
            NativeAdminAttachment(
                fileId = 1L,
                fileKey = "uploads/1/2/banner-promo.png",
                filename = "banner-promo.png",
                mimeType = "image/png",
                fileSize = imgBytes.size.toLong(),
                previewBytes = imgBytes,
                originalBytes = imgBytes,
                currentBytes = imgBytes,
                isEdited = true,
            ),
            NativeAdminAttachment(
                fileId = 2L,
                fileKey = "uploads/1/2/video-demo.mp4",
                filename = "video-demo.mp4",
                mimeType = "video/mp4",
                fileSize = 4096L,
                localVideoUri = "content://media/video/2",
                durationMs = 24_000L,
            ),
            NativeAdminAttachment(
                fileId = 3L,
                fileKey = "uploads/1/2/aviso-voz.mp3",
                filename = "aviso-voz.mp3",
                mimeType = "audio/mpeg",
                fileSize = 2048L,
                localVideoUri = "content://media/audio/3",
            ),
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(
                        NativeAdminUiData(
                            users = users,
                            feedbackSegments = listOf("generic", "vip", "renovacao"),
                            attachments = attachments,
                        ),
                    ),
                    onRefresh = {},
                    onSend = { _, _, _, _, _, _, _ -> },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                    isOwner = false,
                    onBack = {},
                    contentHorizontalPadding = 12.dp,
                    fillViewport = true,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("composer-back").assertIsDisplayed()
        compose.onNodeWithText("Nova mensagem").assertIsDisplayed()
        compose.onNodeWithTag("composer-templates-toggle").assertIsDisplayed()
        compose.onNodeWithText("DESTINATÁRIOS").assertIsDisplayed()
        compose.onNodeWithTag("composer-segment-select").assertIsDisplayed()
        compose.onNodeWithText("Anexos (3/20)").assertIsDisplayed()

        val clipBounds = compose.onNodeWithTag("composer-open-media").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val inputBounds = compose.onNodeWithTag("composer-message-input").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val sendBounds = compose.onNodeWithTag("composer-send-button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(clipBounds.left < inputBounds.left)
        assertTrue(inputBounds.right <= sendBounds.left)

        // Capture dark-themed visual evidence of the PWA-parity composer with attachments.
        Thread.sleep(300)
        saveScreenshot("evidencia_mensagens_pwa_100.png")
    }
}

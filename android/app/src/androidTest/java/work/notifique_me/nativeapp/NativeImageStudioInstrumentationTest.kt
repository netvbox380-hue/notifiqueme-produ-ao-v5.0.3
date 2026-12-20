package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.studio.NativeImageStudioEngine
import work.notifique_me.nativeapp.studio.NativeStudioInitialInput
import work.notifique_me.nativeapp.studio.StudioCutoutShape
import work.notifique_me.nativeapp.studio.StudioExportFormat
import work.notifique_me.nativeapp.studio.StudioFilterId
import work.notifique_me.nativeapp.studio.StudioMode
import work.notifique_me.nativeapp.studio.initialStudioDocument
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class NativeImageStudioInstrumentationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private inline fun <T> testStage(name: String, block: () -> T): T {
        try {
            return block()
        } catch (failure: AssertionError) {
            throw AssertionError("$name failed: ${failure.message}", failure)
        } catch (failure: IllegalStateException) {
            throw AssertionError("$name failed: ${failure.message}", failure)
        }
    }

    private fun makeSamplePng(): ByteArray {
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        for (y in 0 until 96) {
            for (x in 0 until 96) {
                val border = x < 12 || x >= 84 || y < 12 || y >= 84
                bmp.setPixel(x, y, if (border) Color.WHITE else Color.rgb(30, 120, 240))
            }
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun realAndroidGraphicsPreservesTransparencyAndFormats() {
        val bytes = makeSamplePng()
        val decoded = NativeImageStudioEngine.decodeBoundedBitmap(bytes)
        assertNotNull(decoded)

        val doc = initialStudioDocument(StudioMode.Sticker).copy(
            baseAssetKey = "base",
            baseWidth = 96,
            baseHeight = 96,
            cutoutShape = StudioCutoutShape.Circle,
            filter = StudioFilterId.Warm,
            stickerBorderWidth = 6,
            stickerShadow = true,
        )
        val rendered = NativeImageStudioEngine.renderDocument(doc, mapOf("base" to decoded!!))
        assertEquals(512, rendered.width)
        assertEquals(0, Color.alpha(rendered.getPixel(1, 1)))
        assertTrue(Color.alpha(rendered.getPixel(256, 256)) > 200)

        val png = NativeImageStudioEngine.exportBitmap(rendered, StudioExportFormat.Png, 100)
        val redecoded = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertNotNull(redecoded)
        assertEquals(0, Color.alpha(redecoded.getPixel(1, 1)))

        decoded.recycle()
        rendered.recycle()
        redecoded.recycle()
    }

    @Test
    fun selectedComposerImagePencilOpensStudioOnlyOnDemand() {
        val landscape = InstrumentationRegistry.getArguments().getString("viewport") == "landscape"
        if (landscape) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }
        val expectedOrientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.activity.resources.configuration.orientation == expectedOrientation
        }

        val bytes = makeSamplePng()
        var attached = false
        compose.setContent {
            NotifiqueMePwaTheme {
                PwaPage(PwaWindowInfo(320.dp)) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData(attachments = emptyList())),
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachStudioExport = { _, _, _, _, _ -> attached = true },
                        initialComposerImage = NativeStudioInitialInput(
                            initialBytes = bytes,
                            originalBytes = bytes,
                            filename = "foto-galeria.png",
                            mimeType = "image/png",
                            initialMode = StudioMode.Photo,
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        testStage("Selected image preview appears first") {
            compose.onNodeWithTag("composer-selected-image-preview").assertIsDisplayed()
            assertTrue(
                "O editor não deve abrir antes de o usuário tocar no lápis",
                compose.onAllNodesWithTag("native-image-studio").fetchSemanticsNodes().isEmpty(),
            )
        }
        testStage("Selected image pencil opens the integrated studio") {
            compose.onNodeWithTag("composer-selected-image-edit-pencil").assertIsDisplayed().performClick()
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithTag("native-image-studio").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("native-image-studio").assertIsDisplayed()
        assertFalse("Abrir o editor não pode anexar/enviar a imagem antes da exportação", attached)
        assertTrue(
            "A pré-visualização de seleção deve fechar ao entrar no editor",
            compose.onAllNodesWithTag("composer-selected-image-preview").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun composerThumbnailPreviewAndIntegratedStudioWorkOnDevice() {
        val landscape = InstrumentationRegistry.getArguments().getString("viewport") == "landscape"
        if (landscape) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }
        val expectedOrientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.activity.resources.configuration.orientation == expectedOrientation
        }

        val bytes = makeSamplePng()
        val adminState = NativeAdminUiState.Loaded(
            NativeAdminUiData(
                attachments = listOf(
                    NativeAdminAttachment(
                        fileId = 55L,
                        fileKey = "uploads/1/2/photo.png",
                        filename = "photo.png",
                        mimeType = "image/png",
                        fileSize = bytes.size.toLong(),
                        previewBytes = bytes,
                        originalBytes = bytes,
                    ),
                ),
            ),
        )

        var exportedBytes: ByteArray? = null
        var exportedMime: String? = null
        var exportedFilename: String? = null
        compose.setContent {
            NotifiqueMePwaTheme {
                PwaPage(PwaWindowInfo(320.dp)) {
                    NativeComposerPage(
                        state = adminState,
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachStudioExport = { filename, mime, data, _, _ ->
                            exportedFilename = filename
                            exportedMime = mime
                            exportedBytes = data
                        },
                        initialComposerImage = NativeStudioInitialInput(
                            initialBytes = bytes,
                            originalBytes = bytes,
                            filename = "selecionada.png",
                            mimeType = "image/png",
                            initialMode = StudioMode.Photo,
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        testStage("Selected gallery image opens preview without auto-opening studio") {
            compose.onNodeWithTag("composer-selected-image-preview").assertIsDisplayed()
            assertTrue(
                "O Estúdio Visual não deve abrir automaticamente após selecionar a foto",
                compose.onAllNodesWithTag("native-image-studio").fetchSemanticsNodes().isEmpty(),
            )
        }
        testStage("Attach selected original image without editing") {
            compose.onNodeWithTag("composer-attach-image-unchanged").assertIsDisplayed().performClick()
        }
        compose.waitUntil(timeoutMillis = 5_000) { exportedBytes != null }
        assertEquals("selecionada.png", exportedFilename)
        assertEquals("image/png", exportedMime)
        assertTrue("A imagem original deve ser anexada sem alteração", exportedBytes!!.contentEquals(bytes))

        // Thumbnail exists and is displayed
        testStage("Composer attachment thumbnail") {
            compose.onNodeWithTag("composer-attachment-thumb-55").performScrollTo().assertIsDisplayed()
        }
        // Open fullscreen photo preview
        testStage("Open attachment preview") {
            compose.onNodeWithText("Visualizar").performScrollTo().performClick()
        }
        compose.waitForIdle()
        testStage("Attachment preview visible") {
            compose.onNodeWithTag("composer-photo-fullscreen").assertIsDisplayed()
        }
        // The image viewer itself exposes the contextual pencil action, like WhatsApp.
        testStage("Open image editor from viewer pencil") {
            compose.onNodeWithTag("composer-image-edit-pencil").assertIsDisplayed().performClick()
        }
        compose.waitForIdle()
        // The integrated studio edits the same image and returns the exported result to the composer.
        compose.waitForIdle()
        testStage("Image studio dialog visible") {
            compose.onNodeWithTag("native-image-studio").assertIsDisplayed()
        }
        val dialogBounds = compose.onNodeWithTag("native-image-studio").fetchSemanticsNode().boundsInRoot
        if (landscape) {
            assertTrue("O passe landscape deve produzir janela mais larga que alta: $dialogBounds", dialogBounds.width > dialogBounds.height)
        }
        testStage("Studio header controls visible and contained") {
            listOf("Estúdio Visual", "Fechar", "Desfazer", "Refazer", "Prévia", "Anexar").forEach { label ->
                val headerNode = compose.onNodeWithText(label)
                headerNode.assertIsDisplayed()
                val bounds = headerNode.fetchSemanticsNode().boundsInRoot
                assertTrue("$label deve ter bounds úteis", bounds.width > 0f && bounds.height > 0f)
                assertTrue("$label deve estar dentro da janela", bounds.left >= dialogBounds.left && bounds.right <= dialogBounds.right)
                assertTrue("$label deve estar dentro da janela", bounds.top >= dialogBounds.top && bounds.bottom <= dialogBounds.bottom)
            }
        }
        testStage("Open text tools tab") {
            compose.onNodeWithTag("studio-tab-text").performScrollTo().performClick()
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("studio-text-tools-panel").fetchSemanticsNodes().isNotEmpty()
        }
        testStage("Canvas and text tools exist") {
            compose.onNodeWithTag("studio-canvas-stage").assertExists()
            compose.onNodeWithTag("studio-tool-panel").assertExists()
            compose.onNodeWithTag("studio-text-tools-panel").assertExists()
        }
        testStage("Text layer is created directly while typing; no separate Upload action") {
            val textInput = compose.onNodeWithTag("studio-text-draft-input")
            textInput.performScrollTo().performTextInput("Notifique-me")
            compose.onNodeWithTag("studio-selected-text-layer-tools").assertIsDisplayed()
            assertTrue(
                "A ação artificial Upload deve estar ausente",
                compose.onAllNodesWithText("Upload").fetchSemanticsNodes().isEmpty(),
            )
        }

        val attachButton = compose.onNodeWithText("Anexar")
        attachButton.assertIsDisplayed()
        assertTrue(
            "A ferramenta de texto não deve exigir uma ação separada Upload",
            compose.onAllNodesWithText("Upload").fetchSemanticsNodes().isEmpty(),
        )
        attachButton.performClick()
        compose.waitUntil(timeoutMillis = 10_000) { exportedBytes != null }

        assertEquals("image/png", exportedMime)
        assertTrue((exportedBytes?.size ?: 0) > 100)
    }
}

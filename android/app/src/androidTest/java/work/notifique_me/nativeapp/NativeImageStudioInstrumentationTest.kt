package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.studio.NativeImageStudioEngine
import work.notifique_me.nativeapp.studio.StudioCutoutShape
import work.notifique_me.nativeapp.studio.StudioExportFormat
import work.notifique_me.nativeapp.studio.StudioFilterId
import work.notifique_me.nativeapp.studio.StudioMode
import work.notifique_me.nativeapp.studio.initialStudioDocument
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class NativeImageStudioInstrumentationTest {

    @get:Rule
    val compose = createComposeRule()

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
    fun composerThumbnailPreviewAndIntegratedStudioWorkOnDevice() {
        android.util.Log.i("StudioDiag", "S01 test-enter")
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
        android.util.Log.i("StudioDiag", "S02 before-setContent")
        compose.setContent {
            NotifiqueMePwaTheme {
                PwaPage(PwaWindowInfo(320.dp)) {
                    NativeComposerPage(
                        state = adminState,
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachStudioExport = { _, mime, data, _, _ ->
                            exportedMime = mime
                            exportedBytes = data
                        },
                    )
                }
            }
        }
        android.util.Log.i("StudioDiag", "S03 after-setContent-before-idle")
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S04 after-initial-idle")

        // Thumbnail exists and is displayed
        android.util.Log.i("StudioDiag", "S05 before-thumbnail")
        compose.onNodeWithTag("composer-attachment-thumb-55").performScrollTo().assertIsDisplayed()
        android.util.Log.i("StudioDiag", "S06 after-thumbnail")

        // Open fullscreen photo preview
        android.util.Log.i("StudioDiag", "S07 before-preview-open")
        compose.onNodeWithText("Visualizar").performScrollTo().performClick()
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S08 after-preview-open-idle")
        compose.onNodeWithTag("composer-photo-fullscreen").assertIsDisplayed()
        compose.onNodeWithText("Fechar").performClick()
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S09 after-preview-close-idle")

        // Open integrated studio, add text, and attach exported PNG
        android.util.Log.i("StudioDiag", "S10 before-studio-open")
        compose.onNodeWithText("Editar").performScrollTo().performClick()
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S11 after-studio-open-idle")
        compose.onNodeWithTag("native-image-studio").assertIsDisplayed()
        compose.onNodeWithTag("studio-tab-text").performScrollTo().performClick()
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S12 after-text-tab-idle")
        compose.onNodeWithTag("studio-canvas-stage").assertExists()
        compose.onNodeWithTag("studio-tool-panel").assertExists()
        android.util.Log.i("StudioDiag", "S12a before-add-text-query")
        val addTextButton = compose.onNodeWithText("Adicionar")
        val dialogBounds = compose.onNodeWithTag("native-image-studio").fetchSemanticsNode().boundsInRoot
        val panelBounds = compose.onNodeWithTag("studio-tool-panel").fetchSemanticsNode().boundsInRoot
        val canvasBounds = compose.onNodeWithTag("studio-canvas-stage").fetchSemanticsNode().boundsInRoot
        val addBounds = addTextButton.fetchSemanticsNode().boundsInRoot
        android.util.Log.i(
            "StudioDiag",
            "pre-scroll-bounds dialog=$dialogBounds panel=$panelBounds canvas=$canvasBounds add=$addBounds",
        )
        compose.onNodeWithTag("native-image-studio").printToLog("StudioDialogSemantics")
        compose.onNodeWithTag("studio-tool-panel").printToLog("StudioToolPanelSemantics")
        addTextButton.performScrollTo().assertIsDisplayed()
        android.util.Log.i("StudioDiag", "S12b add-text-button-displayed")
        addTextButton.performClick()
        android.util.Log.i("StudioDiag", "S12c add-text-click-returned")
        compose.waitForIdle()
        android.util.Log.i("StudioDiag", "S13 after-add-text-idle")

        android.util.Log.i("StudioDiag", "S13a before-attach-query")
        val attachButton = compose.onNodeWithText("Anexar")
        attachButton.assertIsDisplayed()
        android.util.Log.i("StudioDiag", "S13b attach-button-displayed")
        attachButton.performClick()
        android.util.Log.i("StudioDiag", "S14 after-attach-click")
        compose.waitUntil(timeoutMillis = 10_000) { exportedBytes != null }

        assertEquals("image/png", exportedMime)
        assertTrue((exportedBytes?.size ?: 0) > 100)
    }
}

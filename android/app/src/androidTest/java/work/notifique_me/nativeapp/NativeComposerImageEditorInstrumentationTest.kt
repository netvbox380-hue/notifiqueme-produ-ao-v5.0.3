package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class NativeComposerImageEditorInstrumentationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun samplePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            bitmap.setPixel(x, y, if (x < 10 || x >= 110 || y < 10 || y >= 70) Color.WHITE else Color.BLUE)
        }
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private fun openEditor(
        bytes: ByteArray,
        onAttach: (String, String, ByteArray, Long?, Boolean) -> Unit,
    ) {
        compose.setContent {
            NotifiqueMePwaTheme {
                PwaPage(PwaWindowInfo(360.dp)) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData()),
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachImage = onAttach,
                        initialComposerImage = NativeComposerImage(
                            initialBytes = bytes,
                            originalBytes = bytes,
                            filename = "foto-original.png",
                            mimeType = "image/png",
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("composer-selected-image-edit-pencil").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-editor-preview").assertIsDisplayed()
    }

    @Test
    fun originalImageIsAttachedWithoutReencoding() {
        val original = samplePng()
        var result: ByteArray? = null
        var mime: String? = null
        var edited = true
        openEditor(original) { _, outputMime, bytes, _, isEdited ->
            mime = outputMime
            result = bytes
            edited = isEdited
        }

        compose.onNodeWithTag("composer-image-use-original").performClick()
        compose.waitUntil(5_000) { result != null }
        assertEquals("image/png", mime)
        assertFalse(edited)
        assertTrue("Original bytes must be passed without re-encoding", result!!.contentEquals(original))
    }

    @Test
    fun rotatedFlippedCroppedImageWithShapesAndTextIsExportedAsSquarePng() {
        val original = samplePng()
        var result: ByteArray? = null
        var mime: String? = null
        var edited = false
        openEditor(original) { _, outputMime, bytes, _, isEdited ->
            mime = outputMime
            result = bytes
            edited = isEdited
        }

        compose.onNodeWithTag("composer-image-transform").performClick()
        compose.onNodeWithTag("composer-image-rotate").performClick()
        compose.onNodeWithTag("composer-image-flip-h").performClick()
        compose.onNodeWithTag("composer-image-undo").performClick()
        compose.onNodeWithTag("composer-image-redo").performClick()

        compose.onNodeWithTag("composer-image-crop").performClick()
        compose.onNodeWithTag("composer-image-crop-ratio-square").performClick()
        compose.onNodeWithTag("composer-image-crop-apply").performClick()

        compose.onNodeWithTag("composer-image-tool-shapes").performClick()
        compose.onNodeWithTag("composer-image-shape-arrow").performClick()

        compose.onNodeWithTag("composer-image-tool-text").performClick()
        compose.onNodeWithTag("composer-image-text").performTextInput("Olá")
        compose.onNodeWithTag("composer-image-confirm").performClick()
        compose.waitUntil(10_000) { result != null }

        assertEquals("image/png", mime)
        assertTrue("Edited image must be marked as edited", edited)
        val output = BitmapFactory.decodeByteArray(result, 0, result!!.size)
        assertNotNull(output)
        assertEquals("Square crop must be exported", output!!.width, output.height)
        assertTrue("Edited export must be non-empty", result!!.isNotEmpty())
        output.recycle()
    }
}

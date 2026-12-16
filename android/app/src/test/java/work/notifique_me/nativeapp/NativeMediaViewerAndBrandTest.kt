package work.notifique_me.nativeapp

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeMediaViewerAndBrandTest {
    @get:Rule
    val compose = createComposeRule()

    private fun samplePngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.rgb(25, 195, 88))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun zoomViewportMathClampsScalePanAndDoubleTap() {
        val size = IntSize(1000, 800)

        // Scale bounds 1x..5x
        assertEquals(1f, ZoomViewportMath.clampScale(0.4f), 0.001f)
        assertEquals(5f, ZoomViewportMath.clampScale(9f), 0.001f)

        // Pan reset at 1x
        assertEquals(Offset.Zero, ZoomViewportMath.clampOffset(Offset(200f, -200f), 1f, size))

        // Pan clamped at 2.5x (maxX = 750, maxY = 600)
        val clamped = ZoomViewportMath.clampOffset(Offset(1200f, -900f), 2.5f, size)
        assertEquals(750f, clamped.x, 0.01f)
        assertEquals(-600f, clamped.y, 0.01f)

        // Double tap toggles 1x -> 2.5x -> 1x
        val (zoomedScale, zoomedOffset) = ZoomViewportMath.doubleTapTarget(Offset(250f, 200f), 1f, size)
        assertEquals(2.5f, zoomedScale, 0.01f)
        assertTrue(zoomedOffset.x > 0f && zoomedOffset.y > 0f)
        val (resetScale, resetOffset) = ZoomViewportMath.doubleTapTarget(Offset(250f, 200f), zoomedScale, size)
        assertEquals(1f, resetScale, 0.01f)
        assertEquals(Offset.Zero, resetOffset)

        // Pinch transform scales up smoothly and clamps
        val (pinchScale, pinchOffset) = ZoomViewportMath.applyPinchTransform(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            centroid = Offset(500f, 400f),
            panChange = Offset(40f, -30f),
            zoomChange = 2f,
            containerSize = size,
        )
        assertEquals(2f, pinchScale, 0.01f)
        assertEquals(40f, pinchOffset.x, 0.01f)
        assertEquals(-30f, pinchOffset.y, 0.01f)
    }

    @Test
    fun videoDurationFormattingCoversEdgeCases() {
        assertNull(NativeVideoThumbnails.formatDuration(null))
        assertNull(NativeVideoThumbnails.formatDuration(0L))
        assertNull(NativeVideoThumbnails.formatDuration(-100L))
        assertEquals("0:05", NativeVideoThumbnails.formatDuration(5_000L))
        assertEquals("0:14", NativeVideoThumbnails.formatDuration(14_200L))
        assertEquals("2:05", NativeVideoThumbnails.formatDuration(125_000L))
        assertEquals("1:01:05", NativeVideoThumbnails.formatDuration(3_665_000L))
    }

    @Test
    fun exifOrientationParserHandlesNonJpegAndRotatedJpeg() {
        assertEquals(1, NativeVideoThumbnails.readJpegExifOrientation(samplePngBytes()))
        // Minimal valid JPEG with APP1 Exif TIFF little-endian orientation tag = 6 (90° CW)
        // APP1 segment length = 2 (len) + 6 (Exif\0\0) + 8 (TIFF header) + 2 (count) + 12 (IFD entry) = 30 (0x001E)
        val rotatedJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE1.toByte(), 0x00, 0x1E,
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0x00, 0x00,
            'I'.code.toByte(), 'I'.code.toByte(), 0x2A, 0x00,
            0x08, 0x00, 0x00, 0x00,
            0x01, 0x00,
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
            0xFF.toByte(), 0xD9.toByte(),
        )
        assertEquals(6, NativeVideoThumbnails.readJpegExifOrientation(rotatedJpeg))
    }

    @Test
    fun fullscreenImageViewerRendersLoadingErrorRetryAndClose() {
        var retried = false
        var closed = false
        compose.setContent {
            NativeFullscreenImageDialog(
                title = "Foto recebida.png",
                imageModel = null,
                isLoading = false,
                error = "Imagem não encontrada",
                onRetry = { retried = true },
                onDismiss = { closed = true },
            )
        }
        compose.onNodeWithTag("fullscreen-image-viewer").assertIsDisplayed()
        compose.onNodeWithText("Imagem não encontrada").assertIsDisplayed()
        compose.onNodeWithText("Tentar novamente").performClick()
        compose.onNodeWithTag("fullscreen-image-close").performClick()
        compose.runOnIdle {
            assertTrue(retried)
            assertTrue(closed)
        }
    }

    @Test
    fun composerShowsRealVideoThumbnailAndDurationBeforeSend() {
        val frameThumb = samplePngBytes()
        val videoAttachment = NativeAdminAttachment(
            fileId = 901L,
            fileKey = "uploads/1/1/demo.mp4",
            filename = "demo-produto.mp4",
            mimeType = "video/mp4",
            fileSize = 2_400_000L,
            previewBytes = frameThumb,
            durationMs = 14_000L,
            localVideoUri = "content://media/external/video/901",
        )
        compose.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(
                        NativeAdminUiData(attachments = listOf(videoAttachment)),
                    ),
                    onRefresh = {},
                    onSend = { _, _, _, _, _, _, _ -> },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                )
            }
        }
        compose.onNodeWithTag("composer-video-thumb-901").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("demo-produto.mp4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0:14").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Reproduzir").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun officialNotifiqueMeBrandResourcesResolveCleanly() {
        val ctx = RuntimeEnvironment.getApplication()
        assertNotNull(ctx.getDrawable(R.mipmap.ic_launcher))
        assertNotNull(ctx.getDrawable(R.mipmap.ic_launcher_round))
        assertNotNull(ctx.getDrawable(R.drawable.ic_launcher))
        assertNotNull(ctx.getDrawable(R.drawable.ic_notification_n))
        assertNotNull(ctx.getDrawable(R.drawable.pwa_logo))
    }
}

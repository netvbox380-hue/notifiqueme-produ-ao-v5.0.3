package work.notifique_me.nativeapp

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class NativeMediaAndBrandAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    private fun samplePngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.rgb(11, 18, 32))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun fullscreenImageViewerSupportsPinchZoomDoubleTapAndCloseOnRealDevice() {
        var dismissed = false
        val bytes = samplePngBytes()
        compose.setContent {
            NativeFullscreenImageDialog(
                title = "Foto recebida.png",
                imageModel = bytes,
                onDismiss = { dismissed = true },
                imageTestTag = "inbox-image-preview",
            )
        }

        compose.onNodeWithTag("fullscreen-image-viewer").assertIsDisplayed()
        compose.onNodeWithTag("inbox-image-preview").assertIsDisplayed()

        // 1. Pinch-to-zoom enlarges image and surfaces the zoom reset indicator.
        compose.onNodeWithTag("inbox-image-preview").performTouchInput {
            val cx = centerX
            val cy = centerY
            pinch(
                start0 = Offset(cx - 40f, cy),
                end0 = Offset(cx - 180f, cy),
                start1 = Offset(cx + 40f, cy),
                end1 = Offset(cx + 180f, cy),
                durationMillis = 250L,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("fullscreen-image-reset-zoom").assertIsDisplayed().performClick()
        compose.waitForIdle()

        // 2. Double-tap toggles zoom in (2.5x) and second double-tap returns to 1x.
        compose.onNodeWithTag("inbox-image-preview").performTouchInput {
            doubleClick(center)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("fullscreen-image-reset-zoom").assertIsDisplayed()

        compose.onNodeWithTag("inbox-image-preview").performTouchInput {
            doubleClick(center)
        }
        compose.waitForIdle()

        // 3. Explicit close button dismisses cleanly.
        compose.onNodeWithTag("fullscreen-image-close").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test
    fun composerRendersRealVideoThumbnailAndDurationPillOnDevice() {
        val videoAttachment = NativeAdminAttachment(
            fileId = 505L,
            fileKey = "uploads/1/1/clip.mp4",
            filename = "video-teste.mp4",
            mimeType = "video/mp4",
            fileSize = 3_100_000L,
            previewBytes = samplePngBytes(),
            durationMs = 27_000L,
            localVideoUri = "content://media/external/video/505",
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
        compose.onNodeWithTag("composer-video-thumb-505").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("video-teste.mp4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0:27").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Reproduzir").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun officialNotifiqueMeLauncherAndNotificationIconsInflateCleanly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val launcher = ctx.getDrawable(R.mipmap.ic_launcher)
        val round = ctx.getDrawable(R.mipmap.ic_launcher_round)
        val notif = ctx.getDrawable(R.drawable.ic_notification_n)
        val brand = ctx.getDrawable(R.drawable.pwa_logo)
        assertNotNull(launcher)
        assertNotNull(round)
        assertNotNull(notif)
        assertNotNull(brand)
        assertTrue(launcher!!.intrinsicWidth > 0 && launcher.intrinsicHeight > 0)
        assertTrue(notif!!.intrinsicWidth > 0 && notif.intrinsicHeight > 0)
        assertTrue(brand!!.intrinsicWidth > 0 && brand.intrinsicHeight > 0)
    }
}

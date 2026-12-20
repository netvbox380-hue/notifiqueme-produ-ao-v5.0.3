package work.notifique_me.nativeapp.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import work.notifique_me.nativeapp.NativeComposerPage
import work.notifique_me.nativeapp.NotifiqueMePwaTheme
import work.notifique_me.nativeapp.PwaPage
import work.notifique_me.nativeapp.PwaWindowInfo
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeImageStudioUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun samplePngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun composerShowsRealThumbnailAndOpensIntegratedStudioWithAllTabsAndStickers() {
        val imgBytes = samplePngBytes()
        val sticker = NativePersonalSticker(
            id = 77L,
            tenantId = 1L,
            userId = 2L,
            fileId = 88L,
            name = "Selo PWA Sync",
            category = "promocoes",
            fileKey = "uploads/1/2/stickers/selo.png",
            mimeType = "image/png",
            width = 512,
            height = 512,
            fileSize = imgBytes.size.toLong(),
            hasTransparency = true,
            sourcePlatform = "pwa",
            mediaUrl = "/api/media?fileKey=uploads%2F1%2F2%2Fstickers%2Fselo.png",
        )
        val stickersState = NativeStickersUiState(
            stickers = listOf(sticker),
            bytesByFileKey = mapOf(sticker.fileKey to imgBytes),
        )
        val adminState = NativeAdminUiState.Loaded(
            NativeAdminUiData(
                attachments = listOf(
                    NativeAdminAttachment(
                        fileId = 10L,
                        fileKey = "uploads/1/2/foto.png",
                        filename = "foto-teste.png",
                        mimeType = "image/png",
                        fileSize = imgBytes.size.toLong(),
                        previewBytes = imgBytes,
                        originalBytes = imgBytes,
                    ),
                ),
            ),
        )

        var refreshedStickers = false
        compose.setContent {
            NotifiqueMePwaTheme {
                PwaPage(PwaWindowInfo(360.dp)) {
                    NativeComposerPage(
                        state = adminState,
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        stickersState = stickersState,
                        onRefreshStickers = { refreshedStickers = true },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Composer shows the real photo thumbnail and the media entry point; editing is contextual.
        compose.onNodeWithTag("composer-attachment-thumb-10").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Visualizar").assertExists()
        compose.onNodeWithTag("composer-open-studio").performScrollTo().assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Título").fetchSemanticsNodes().size)
        compose.onNodeWithTag("composer-open-studio").performScrollTo().performClick()
        compose.onNodeWithText("Escolher foto na galeria").assertIsDisplayed()
        compose.onNodeWithText("Criar imagem ou figurinha").assertIsDisplayed()
        compose.onNodeWithText("Vídeo ou áudio").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()

        // Open the photo preview, then enter the integrated studio through its contextual pencil.
        compose.onNodeWithText("Visualizar").performScrollTo().performClick()
        compose.onNodeWithTag("composer-photo-fullscreen").assertIsDisplayed()
        compose.onNodeWithTag("composer-image-edit-pencil").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertTrue(refreshedStickers)
        compose.onNodeWithTag("native-image-studio").assertIsDisplayed()
        compose.onNodeWithText("Estúdio Visual").assertIsDisplayed()

        // Switch across tabs and verify zero layout crashes + synced personal sticker visible
        listOf("crop", "adjust", "text", "draw", "stickers", "layers", "export").forEach { tabId ->
            compose.onNodeWithTag("studio-tab-$tabId").performScrollTo().performClick()
            compose.waitForIdle()
        }

        // Go back to Figurinhas tab and confirm synced PWA sticker is listed
        compose.onNodeWithTag("studio-tab-stickers").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Selo PWA Sync").performScrollTo().assertIsDisplayed()
    }
}

package work.notifique_me.nativeapp.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.inspector.WindowInspector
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import work.notifique_me.nativeapp.NativeComposerImage
import work.notifique_me.nativeapp.NativeComposerPage
import work.notifique_me.nativeapp.NotifiqueMePwaTheme
import work.notifique_me.nativeapp.PwaWindowInfo
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativeAdminUiData
import work.notifique_me.nativeapp.auth.NativeAdminUiState
import work.notifique_me.nativeapp.auth.NativeAdminUser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeImageEditorUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun maybeSaveScreenshot(filename: String) {
        val dir = System.getenv("CAPTURE_SCREENSHOTS_DIR")?.takeIf { it.isNotBlank() } ?: return
        compose.runOnIdle {
            val views = WindowInspector.getGlobalWindowViews()
            val targetView = views.lastOrNull { it.width > 0 && it.height > 0 } ?: return@runOnIdle
            val bmp = Bitmap.createBitmap(targetView.width, targetView.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            targetView.draw(canvas)
            val outDir = File(dir).apply { mkdirs() }
            FileOutputStream(File(outDir, filename)).use { stream ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bmp.recycle()
        }
    }

    private fun samplePngBytes(w: Int = 120, h: Int = 80): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun composerParityOwnerHidesSegmentsSingleErrorSingleClipAndMediaActions() {
        val imgBytes = samplePngBytes()
        val attachments = listOf(
            NativeAdminAttachment(
                fileId = 1L,
                fileKey = "uploads/1/2/foto.png",
                filename = "foto.png",
                mimeType = "image/png",
                fileSize = imgBytes.size.toLong(),
                previewBytes = imgBytes,
                originalBytes = imgBytes,
                currentBytes = imgBytes,
            ),
            NativeAdminAttachment(
                fileId = 2L,
                fileKey = "uploads/1/2/video.mp4",
                filename = "video.mp4",
                mimeType = "video/mp4",
                fileSize = 2048L,
                localVideoUri = "content://media/video/2",
                durationMs = 12_000L,
            ),
            NativeAdminAttachment(
                fileId = 3L,
                fileKey = "uploads/1/2/audio.mp3",
                filename = "audio.mp3",
                mimeType = "audio/mpeg",
                fileSize = 1024L,
                localVideoUri = "content://media/audio/3",
            ),
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(
                            NativeAdminUiData(
                                users = listOf(NativeAdminUser(10L, "Admin 1", "admin1", "a@test.com", null, emptyList(), 0, 0, 0, 0)),
                                feedbackSegments = listOf("generic", "vip"),
                                attachments = attachments,
                                error = "Erro único de teste",
                            ),
                        ),
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        isOwner = true,
                        onBack = {},
                        contentHorizontalPadding = 12.dp,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Single error banner (not duplicated in wrapper + SendPanel)
        compose.onAllNodesWithText("Erro único de teste").assertCountEquals(1)
        // Single clip trigger button
        compose.onAllNodesWithTag("composer-open-media").assertCountEquals(1)
        // Owner hides reaction segments (matching PWA)
        compose.onAllNodesWithText("Segmento de reações").assertCountEquals(0)
        compose.onAllNodesWithText("REAÇÕES DO SEGMENTO").assertCountEquals(0)
        compose.onAllNodesWithTag("composer-segment-select").assertCountEquals(0)
        // Header shows Modelos button
        compose.onNodeWithTag("composer-templates-toggle").assertIsDisplayed()
        // All 3 media types show their real contextual actions
        compose.onNodeWithTag("composer-attachment-edit-1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Reproduzir").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("composer-audio-play-3").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun editorFullFlowCropRotateFlipTextShapesUndoRedoPreviewAndReturnPreservingRecipients() {
        val original = samplePngBytes(120, 80)
        var attachedMime: String? = null
        var attachedBytes: ByteArray? = null
        var attachedIsEdited = false
        var sentIds: Set<Long> = emptySet()
        var sentContent = ""

        val users = listOf(
            NativeAdminUser(1L, "Caio", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData(users = users)),
                        onRefresh = {},
                        onSend = { _, body, _, ids, _, _, _ ->
                            sentContent = body
                            sentIds = ids
                        },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachImage = { _, mime, bytes, _, isEdited ->
                            attachedMime = mime
                            attachedBytes = bytes
                            attachedIsEdited = isEdited
                        },
                        initialComposerImage = NativeComposerImage(
                            initialBytes = original,
                            originalBytes = original,
                            filename = "foto-teste.png",
                            mimeType = "image/png",
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()

        // Open editor via pencil icon on selected image preview
        compose.onNodeWithTag("composer-selected-image-edit-pencil").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-editor-preview").assertIsDisplayed()

        // Transform: rotate +90 & flip horizontal
        compose.onNodeWithTag("composer-image-transform").performClick()
        compose.onNodeWithTag("composer-image-rotate").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-flip-h").performClick()
        compose.waitForIdle()

        // Undo & Redo
        compose.onNodeWithTag("composer-image-undo").performClick()
        compose.onNodeWithTag("composer-image-redo").performClick()

        // Crop 1:1 square
        compose.onNodeWithTag("composer-image-crop").performClick()
        compose.onNodeWithTag("composer-image-crop-ratio-square").performClick()
        compose.onNodeWithTag("composer-image-crop-apply").performClick()
        compose.waitForIdle()

        // Shapes: add arrow & toggle fill
        compose.onNodeWithTag("composer-image-tool-shapes").performClick()
        compose.onNodeWithTag("composer-image-shape-arrow").performClick()
        compose.onNodeWithTag("composer-image-shape-circle").performClick()
        compose.onNodeWithTag("composer-image-shape-fill-toggle").performClick()

        // Text overlay
        compose.onNodeWithTag("composer-image-tool-text").performClick()
        compose.onNodeWithTag("composer-image-text").performTextInput("Promo")
        compose.waitForIdle()
        maybeSaveScreenshot("evidencia_editor_imagens.png")

        // Confirm edited export
        compose.onNodeWithTag("composer-image-confirm").performClick()
        compose.waitUntil(10_000) { attachedBytes != null }

        assertEquals("image/png", attachedMime)
        assertTrue(attachedIsEdited)
        val outBmp = BitmapFactory.decodeByteArray(attachedBytes!!, 0, attachedBytes!!.size)
        assertNotNull(outBmp)
        assertEquals(outBmp.width, outBmp.height)
        outBmp.recycle()

        // Back in composer: select recipient, type message, send -> recipient & content preserved
        compose.onNodeWithText("Usuários").performScrollTo().performClick()
        compose.onNodeWithTag("composer-recipient-picker-row-1").performScrollTo().performClick()
        compose.onNodeWithText("Mensagem").performScrollTo().performTextInput("Mensagem com anexo editado")
        compose.onNodeWithText("Enviar mensagem").performScrollTo().performClick()
        compose.onNodeWithText("Enviar").performClick()

        compose.runOnIdle {
            assertEquals(setOf(1L), sentIds)
            assertEquals("Mensagem com anexo editado", sentContent)
        }
    }

    @Test
    fun editorOriginalButtonBypassesReencoding() {
        val original = samplePngBytes(100, 60)
        var attachedBytes: ByteArray? = null
        var isEdited = true

        compose.setContent {
            NotifiqueMePwaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData()),
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachImage = { _, _, bytes, _, edited ->
                            attachedBytes = bytes
                            isEdited = edited
                        },
                        initialComposerImage = NativeComposerImage(
                            initialBytes = original,
                            originalBytes = original,
                            filename = "orig.png",
                            mimeType = "image/png",
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("composer-selected-image-edit-pencil").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-use-original").performClick()
        compose.waitUntil(5_000) { attachedBytes != null }

        assertFalse(isEdited)
        assertTrue(attachedBytes!!.contentEquals(original))
    }

    @Test
    fun editingAttachedImageSupportsDrawPreviewRestoreAndPassesReplaceFileId() {
        val original = samplePngBytes(120, 90)
        var replacedId: Long? = null
        var editedFlag = false
        var exportedBytes: ByteArray? = null

        val existingAttachment = NativeAdminAttachment(
            fileId = 1L,
            fileKey = "uploads/1/2/anexo.png",
            filename = "anexo.png",
            mimeType = "image/png",
            fileSize = original.size.toLong(),
            previewBytes = original,
            originalBytes = original,
            currentBytes = original,
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    NativeComposerPage(
                        state = NativeAdminUiState.Loaded(NativeAdminUiData(attachments = listOf(existingAttachment))),
                        onRefresh = {},
                        onSend = { _, _, _, _, _, _, _ -> },
                        onUpload = { _, _, _ -> },
                        onRemoveAttachment = {},
                        onAttachImage = { _, _, bytes, replaceId, isEdited ->
                            exportedBytes = bytes
                            replacedId = replaceId
                            editedFlag = isEdited
                        },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Open editor directly from existing attached image's "Editar" button
        compose.onNodeWithTag("composer-attachment-edit-1").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-editor-preview").assertIsDisplayed()

        // Draw tool shows pen and highlighter options
        compose.onNodeWithTag("composer-image-tool-draw").performClick()
        compose.onNodeWithText("Caneta").assertIsDisplayed()
        compose.onNodeWithText("Marca-texto").assertIsDisplayed()

        // Apply a transformation, verify Preview dialog (Antes/Depois), then Restore Original
        compose.onNodeWithTag("composer-image-transform").performClick()
        compose.onNodeWithTag("composer-image-rotate").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("composer-image-restore")
                .fetchSemanticsNodes()
                .any { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
        }
        compose.onNodeWithTag("composer-image-preview-btn").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Pré-visualização").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Pré-visualização").assertIsDisplayed()
        compose.onNodeWithText("Antes/Depois").assertIsDisplayed()
        compose.onNodeWithText("Fechar").performClick()
        compose.waitForIdle()

        // Restore original resets modified state cleanly
        compose.onNodeWithTag("composer-image-restore").performClick()
        compose.waitForIdle()

        // Apply edit again and confirm -> must pass replaceFileId = 1L and isEdited = true
        compose.onNodeWithTag("composer-image-transform").performClick()
        compose.onNodeWithTag("composer-image-flip-v").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("composer-image-restore")
                .fetchSemanticsNodes()
                .any { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
        }
        compose.onNodeWithTag("composer-image-confirm").performClick()
        compose.waitUntil(10_000) { exportedBytes != null }

        assertEquals(1L, replacedId)
        assertTrue(editedFlag)
        assertTrue(exportedBytes!!.isNotEmpty())
    }

    @Test
    fun messengerFillViewportLayoutMatchesPwaWithDropdownBubbleAndStickyBar() {
        val imgBytes = samplePngBytes(120, 80)
        val attachments = listOf(
            NativeAdminAttachment(
                fileId = 1L,
                fileKey = "uploads/1/2/foto.png",
                filename = "foto.png",
                mimeType = "image/png",
                fileSize = imgBytes.size.toLong(),
                previewBytes = imgBytes,
                originalBytes = imgBytes,
                currentBytes = imgBytes,
                isEdited = true,
            ),
            NativeAdminAttachment(
                fileId = 2L,
                fileKey = "uploads/1/2/video.mp4",
                filename = "video.mp4",
                mimeType = "video/mp4",
                fileSize = 2048L,
                localVideoUri = "content://media/video/2",
                durationMs = 15_000L,
            ),
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(
                        NativeAdminUiData(
                            users = listOf(NativeAdminUser(1L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0)),
                            feedbackSegments = listOf("generic", "vip"),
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

        // Sticky top header
        compose.onNodeWithTag("composer-back").assertIsDisplayed()
        compose.onNodeWithText("Nova mensagem").assertIsDisplayed()
        compose.onNodeWithTag("composer-templates-toggle").assertIsDisplayed()

        // Unified DESTINATÁRIOS card + segment dropdown selector
        compose.onNodeWithText("DESTINATÁRIOS").assertIsDisplayed()
        compose.onNodeWithText("REAÇÕES DO SEGMENTO").assertIsDisplayed()
        compose.onNodeWithTag("composer-segment-select").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("vip").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("vip").assertIsDisplayed()

        // 2-column attachments chat bubble
        compose.onNodeWithText("Anexos (2/20)").assertIsDisplayed()
        compose.onNodeWithTag("composer-attachment-thumb-1").assertIsDisplayed()
        compose.onNodeWithTag("composer-video-thumb-2").assertIsDisplayed()

        // Sticky bottom messenger bar ordered [ clip ] [ Mensagem ] [ send ]
        val clipBounds = compose.onNodeWithTag("composer-open-media").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val inputBounds = compose.onNodeWithTag("composer-message-input").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val sendBounds = compose.onNodeWithTag("composer-send-button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Paperclip must be left of message input", clipBounds.left < inputBounds.left)
        assertTrue("Send button must be right of message input", inputBounds.right <= sendBounds.left)

        // Fill message so the circular send button highlights in primary color, then capture screenshot.
        compose.onNodeWithTag("composer-message-input").performTextInput("Aviso de atualização disponível!")
        compose.waitForIdle()
        maybeSaveScreenshot("evidencia_mensagens_anexos.png")
    }

    @Test
    fun messengerEmptyStateRendersInPwaDarkTheme() {
        compose.setContent {
            NotifiqueMePwaTheme {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(
                        NativeAdminUiData(
                            users = listOf(
                                NativeAdminUser(1L, "Caio Vinicius", "caio", "caio@test.com", null, emptyList(), 100, 1, 1, 0),
                                NativeAdminUser(2L, "Nubia Santos", "nubia", "nubia@test.com", null, emptyList(), 100, 1, 1, 0),
                                NativeAdminUser(3L, "Gabriel Silva", "gabriel", "gabriel@test.com", null, emptyList(), 100, 1, 1, 0),
                            ),
                            feedbackSegments = listOf("generic", "vip", "renovacao"),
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

        compose.onNodeWithText("Nova mensagem").assertIsDisplayed()
        compose.onNodeWithText("DESTINATÁRIOS").assertIsDisplayed()
        compose.onNodeWithText("Escreva sua mensagem abaixo ou anexe uma imagem, vídeo ou áudio.").assertIsDisplayed()
        compose.onNodeWithTag("composer-open-media").assertIsDisplayed()
        compose.onNodeWithTag("composer-message-input").assertIsDisplayed()
        compose.onNodeWithTag("composer-send-button").assertIsDisplayed()
        maybeSaveScreenshot("evidencia_mensagens_vazio.png")
    }

    @Test
    fun mainActivityUsesAdjustResizeAndComposerDisplaysUploadQueueCountAndMultilineTelegramInput() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, work.notifique_me.nativeapp.MainActivity::class.java),
            0,
        )
        val adjustMode = info.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
        assertEquals(
            "MainActivity must declare adjustResize for edge-to-edge Compose IME handling",
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            adjustMode,
        )

        compose.setContent {
            NotifiqueMePwaTheme {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(
                        NativeAdminUiData(
                            uploadPending = true,
                            uploadQueueCount = 3,
                        ),
                    ),
                    onRefresh = {},
                    onSend = { _, _, _, _, _, _, _ -> },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                    onBack = {},
                    contentHorizontalPadding = 12.dp,
                    fillViewport = true,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Enviando anexo (3 na fila)…").assertIsDisplayed()
        compose.onNodeWithTag("composer-message-input").performTextInput("Linha 1\nLinha 2\nLinha 3")
        compose.waitForIdle()
        compose.onNodeWithText("Linha 1\nLinha 2\nLinha 3").assertIsDisplayed()
    }

    @Test
    fun stickersDialogOpensFromMediaPickerAndAttachesSelectedSticker() {
        val stickerBytes = samplePngBytes(64, 64)
        val sticker = work.notifique_me.nativeapp.auth.NativePersonalSticker(
            id = 7L,
            tenantId = 1L,
            userId = 2L,
            fileId = 70L,
            name = "LogoVIP",
            category = "geral",
            fileKey = "uploads/1/2/stickers/logo.png",
            mimeType = "image/png",
            width = 64,
            height = 64,
            fileSize = stickerBytes.size.toLong(),
            hasTransparency = true,
            sourcePlatform = "android",
            mediaUrl = "/api/media?fileKey=uploads/1/2/stickers/logo.png",
        )
        var preparedStickerId: Long? = null

        compose.setContent {
            NotifiqueMePwaTheme {
                NativeComposerPage(
                    state = NativeAdminUiState.Loaded(NativeAdminUiData()),
                    onRefresh = {},
                    onSend = { _, _, _, _, _, _, _ -> },
                    onUpload = { _, _, _ -> },
                    onRemoveAttachment = {},
                    stickersState = work.notifique_me.nativeapp.auth.NativeStickersUiState(
                        stickers = listOf(sticker),
                        bytesByFileKey = mapOf(sticker.fileKey to stickerBytes),
                    ),
                    onStickersPrepareAttachment = { picked, onReady ->
                        preparedStickerId = picked.id
                        onReady(
                            Result.success(
                                NativeAdminAttachment(
                                    fileId = 700L,
                                    fileKey = "uploads/1/2/copied.png",
                                    filename = "LogoVIP.png",
                                    mimeType = "image/png",
                                    fileSize = stickerBytes.size.toLong(),
                                    isSticker = true,
                                ),
                            ),
                        )
                    },
                    contentHorizontalPadding = 12.dp,
                    fillViewport = true,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("composer-open-media").performClick()
        compose.onNodeWithTag("composer-media-pick-stickers").performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("personal-stickers-dialog").assertIsDisplayed()
        compose.onNodeWithTag("personal-sticker-item-7").assertIsDisplayed()
        compose.onNodeWithText("LogoVIP").assertIsDisplayed()
        compose.onNodeWithTag("personal-sticker-item-7").performClick()
        compose.waitForIdle()

        assertEquals(7L, preparedStickerId)
    }

    @Test
    fun editorStickersToolAddsEmojiOverlayAndExportsModifiedImage() {
        val original = samplePngBytes(120, 120)
        var attachedBytes: ByteArray? = null
        var attachedIsEdited = false

        compose.setContent {
            NotifiqueMePwaTheme {
                work.notifique_me.nativeapp.NativeComposerImageEditor(
                    input = NativeComposerImage(
                        initialBytes = original,
                        originalBytes = original,
                        filename = "foto.png",
                        mimeType = "image/png",
                    ),
                    onConfirm = { _, _, bytes, _, isEdited ->
                        attachedBytes = bytes
                        attachedIsEdited = isEdited
                    },
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("composer-image-tool-stickers").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-image-emoji-🔥").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("composer-image-confirm").performClick()
        compose.waitUntil(10_000) { attachedBytes != null }

        assertTrue(attachedIsEdited)
        assertNotNull(BitmapFactory.decodeByteArray(attachedBytes!!, 0, attachedBytes!!.size))
    }
}

package work.notifique_me.nativeapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.TrendingFlat
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.PanoramaFishEye
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.ShapeLine
import androidx.compose.material.icons.outlined.Square
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.editor.ArrowDragPart
import work.notifique_me.nativeapp.editor.EDITOR_COLORS
import work.notifique_me.nativeapp.editor.EDITOR_MAX_SCALE
import work.notifique_me.nativeapp.editor.EDITOR_MIN_SCALE
import work.notifique_me.nativeapp.editor.EDITOR_QUICK_EMOJIS
import work.notifique_me.nativeapp.editor.EditorCropHandle
import work.notifique_me.nativeapp.editor.EditorCropRatio
import work.notifique_me.nativeapp.editor.EditorHistory
import work.notifique_me.nativeapp.editor.EditorShape
import work.notifique_me.nativeapp.editor.EditorShapeKind
import work.notifique_me.nativeapp.editor.EditorState
import work.notifique_me.nativeapp.editor.EditorStickerOverlay
import work.notifique_me.nativeapp.editor.EditorStroke
import work.notifique_me.nativeapp.editor.EditorTextItem
import work.notifique_me.nativeapp.editor.EditorTool
import work.notifique_me.nativeapp.editor.ImageEditorEngine
import work.notifique_me.nativeapp.editor.NormalizedPoint
import work.notifique_me.nativeapp.editor.NormalizedRect
import work.notifique_me.nativeapp.editor.StickerCutoutShape
import work.notifique_me.nativeapp.editor.StickerCutoutSpec
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun makeImageThumbnailBytes(bytes: ByteArray, maxSide: Int): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide * 2) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
    val thumbnail = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        bitmap
    }
    ByteArrayOutputStream().use { out ->
        thumbnail.compress(Bitmap.CompressFormat.JPEG, 84, out)
        if (thumbnail !== bitmap) thumbnail.recycle()
        bitmap.recycle()
        out.toByteArray()
    }
}.getOrNull()

@Composable
internal fun ComposerImageCheckerboard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        content()
    }
}

internal data class NativeComposerImage(
    val initialBytes: ByteArray? = null,
    val originalBytes: ByteArray? = null,
    val filename: String? = null,
    val mimeType: String? = null,
    val editingAttachmentFileId: Long? = null,
)

private val EditorAccent = Color(0xFF00E5FF)
private val EditorSuccess = Color(0xFF00E676)
private val EditorSurfaceDark = Color(0xFF111318)

/**
 * Full-featured native Jetpack Compose image editor inspired by PessoasAqui `ImageEditorDialog.kt`
 * with WhatsApp/Telegram-grade ergonomics:
 * - Free crop with 8 draggable handles + aspect ratio presets (1:1, 4:5, 4:3, 16:9, 9:16)
 * - Smooth pinch-to-zoom & pan without conflicting with crop handles or drawing
 * - Rotate ±90° & horizontal/vertical flip
 * - Movable, stylable text overlays (bold, outline, background pill, color, size)
 * - Interactive geometric shapes (circle, rectangle, 360° arrow) filled or stroked
 * - Freehand pen & translucent highlighter drawing
 * - Full Undo / Redo history & Restore original
 * - Clean Before/After result preview
 * - High-quality export returning cleanly to the existing composer upload flow
 */
@Composable
internal fun NativeComposerImageEditor(
    input: NativeComposerImage,
    onConfirm: (String, String, ByteArray, Long?, Boolean) -> Unit,
    onDismiss: () -> Unit,
    personalStickers: List<NativePersonalSticker> = emptyList(),
    stickerBytesByFileKey: Map<String, ByteArray> = emptyMap(),
    onRequestStickerBytes: (String) -> Unit = {},
    onSaveAsSticker: ((name: String, category: String, bytes: ByteArray, hasTransparency: Boolean, onDone: (Result<NativePersonalSticker>) -> Unit) -> Unit)? = null,
    openStickerCreatorInitially: Boolean = false,
) {
    val sourceBytes = input.initialBytes ?: input.originalBytes ?: return
    val restoreBytes = input.originalBytes ?: sourceBytes
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val touchRadiusPx = with(density) { 28.dp.toPx() }

    val bitmapStore = remember(input) {
        val map = mutableStateMapOf<Int, Bitmap>()
        runCatching { ImageEditorEngine.decodeBounded(sourceBytes) }.getOrNull()?.let { map[0] = it }
        map
    }
    var nextBitmapId by remember(input) { mutableIntStateOf(1) }

    val sourceOriginalBitmap = remember(input) {
        if (restoreBytes === sourceBytes || restoreBytes.contentEquals(sourceBytes)) {
            bitmapStore[0]
        } else {
            runCatching { ImageEditorEngine.decodeBounded(restoreBytes) }.getOrNull()
        }
    }

    var history by remember(input) { mutableStateOf(EditorHistory(present = EditorState(bitmapId = 0))) }
    val state = history.present
    val currentBitmap = bitmapStore[state.bitmapId] ?: bitmapStore[0]

    var activeTool by remember(input) { mutableStateOf(EditorTool.Select) }
    var cropRatio by remember(input) { mutableStateOf(EditorCropRatio.Free) }
    var cropRect by remember(input) { mutableStateOf(NormalizedRect(0.04f, 0.04f, 0.96f, 0.96f)) }

    var viewportScale by remember(input) { mutableFloatStateOf(1f) }
    var viewportOffset by remember(input) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    var selectedTextId by remember { mutableStateOf<String?>(null) }
    var selectedShapeId by remember { mutableStateOf<String?>(null) }
    var selectedStickerId by remember { mutableStateOf<String?>(null) }
    var textDraft by remember { mutableStateOf("") }
    var activeColorArgb by remember { mutableIntStateOf(0xFF00E676.toInt()) }
    var shapeFilled by remember { mutableStateOf(true) }
    var strokeWidthDp by remember { mutableFloatStateOf(5f) }
    var isHighlighter by remember { mutableStateOf(false) }
    var isBlur by remember { mutableStateOf(false) }

    var stickerCreatorOpen by remember(input) { mutableStateOf(openStickerCreatorInitially && onSaveAsSticker != null) }
    var stickerCutoutShape by remember { mutableStateOf(StickerCutoutShape.AutoBackground) }
    var stickerWhiteBorder by remember { mutableStateOf(true) }
    var stickerTolerance by remember { mutableIntStateOf(36) }
    var stickerName by remember(input) {
        mutableStateOf((input.filename ?: "Figurinha").substringBeforeLast('.').ifBlank { "Figurinha" }.take(60))
    }
    var stickerCategory by remember { mutableStateOf("geral") }
    var stickerPreviewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var stickerSaving by remember { mutableStateOf(false) }

    val decodedStickerBitmaps = remember(stickerBytesByFileKey) {
        buildMap<String, Bitmap> {
            stickerBytesByFileKey.forEach { (key, bytes) ->
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()?.let { put(key, it) }
            }
        }
    }

    var liveStroke by remember { mutableStateOf<EditorStroke?>(null) }
    var previewDialogOpen by remember { mutableStateOf(false) }
    var previewShowOriginal by remember { mutableStateOf(false) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewSizeInfo by remember { mutableStateOf("") }

    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(bitmapStore) {
        onDispose {
            bitmapStore.values.forEach { bmp ->
                if (bmp !== sourceOriginalBitmap && !bmp.isRecycled) bmp.recycle()
            }
            bitmapStore.clear()
            if (sourceOriginalBitmap != null && !sourceOriginalBitmap.isRecycled) {
                sourceOriginalBitmap.recycle()
            }
        }
    }

    fun resetViewport() {
        viewportScale = 1f
        viewportOffset = Offset.Zero
    }

    fun registerBitmap(bmp: Bitmap): Int {
        val id = nextBitmapId++
        bitmapStore[id] = bmp
        return id
    }

    fun commitState(next: EditorState) {
        history = history.push(next)
    }

    fun applyBitmapOp(transform: (Bitmap) -> Bitmap) {
        val base = currentBitmap ?: return
        if (isBusy) return
        isBusy = true
        errorMessage = null
        val snapshotState = state
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val baked = ImageEditorEngine.renderComposite(base, snapshotState)
                    val out = transform(baked)
                    if (out !== baked && !baked.isRecycled) baked.recycle()
                    out
                }
            }.onSuccess { result ->
                val id = registerBitmap(result)
                commitState(
                    EditorState(
                        bitmapId = id,
                        texts = emptyList(),
                        shapes = emptyList(),
                        strokes = emptyList(),
                        hasGeometricChanges = true,
                    ),
                )
                selectedTextId = null
                selectedShapeId = null
                textDraft = ""
                resetViewport()
                if (activeTool == EditorTool.Crop) {
                    cropRect = ImageEditorEngine.initialCropRect(result.width, result.height, cropRatio)
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Não foi possível aplicar esta alteração."
            }
            isBusy = false
        }
    }

    fun openCropMode() {
        val bmp = currentBitmap ?: return
        activeTool = EditorTool.Crop
        selectedTextId = null
        selectedShapeId = null
        resetViewport()
        cropRect = ImageEditorEngine.initialCropRect(bmp.width, bmp.height, cropRatio)
    }

    fun applyCrop() {
        val targetCrop = cropRect
        applyBitmapOp { bmp -> ImageEditorEngine.cropBitmap(bmp, targetCrop) }
        activeTool = EditorTool.Select
    }

    fun addOrUpdateText(newText: String) {
        textDraft = newText
        val existingId = selectedTextId
        if (existingId != null && state.texts.any { it.id == existingId }) {
            if (newText.isBlank()) {
                commitState(state.copy(texts = state.texts.filterNot { it.id == existingId }))
                selectedTextId = null
            } else {
                commitState(
                    state.copy(
                        texts = state.texts.map { if (it.id == existingId) it.copy(text = newText) else it },
                    ),
                )
            }
        } else if (newText.isNotBlank()) {
            val item = EditorTextItem(
                text = newText,
                colorArgb = if (activeColorArgb == 0xFF121212.toInt()) 0xFF121212.toInt() else 0xFFFFFFFF.toInt(),
                outlineColorArgb = if (activeColorArgb == 0xFF121212.toInt()) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(),
            )
            commitState(state.copy(texts = state.texts + item))
            selectedTextId = item.id
        }
    }

    fun addNewTextItem() {
        val content = textDraft.trim().ifBlank { "Texto" }
        val offset = ((state.texts.size % 4) * 0.04f)
        val item = EditorTextItem(
            text = content,
            x = (0.5f + offset).coerceAtMost(0.85f),
            y = (0.5f - offset).coerceAtLeast(0.15f),
            colorArgb = activeColorArgb,
            outlineColorArgb = if (activeColorArgb == 0xFF121212.toInt()) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(),
        )
        commitState(state.copy(texts = state.texts + item))
        selectedTextId = item.id
        selectedShapeId = null
        textDraft = content
    }

    fun addShape(kind: EditorShapeKind) {
        val bmp = currentBitmap ?: return
        val aspect = bmp.width.toFloat() / max(1, bmp.height).toFloat()
        val shape = when (kind) {
            EditorShapeKind.Circle -> EditorShape(
                kind = kind,
                startX = 0.5f,
                startY = 0.5f,
                endX = 0.5f + (0.14f / aspect).coerceIn(0.06f, 0.28f),
                endY = 0.5f,
                colorArgb = activeColorArgb,
                isFilled = shapeFilled,
                strokeWidthDp = strokeWidthDp,
            )
            EditorShapeKind.Rectangle -> EditorShape(
                kind = kind,
                startX = 0.34f,
                startY = 0.36f,
                endX = 0.66f,
                endY = 0.64f,
                colorArgb = activeColorArgb,
                isFilled = shapeFilled,
                strokeWidthDp = strokeWidthDp,
            )
            EditorShapeKind.Arrow -> EditorShape(
                kind = kind,
                startX = 0.32f,
                startY = 0.5f,
                endX = 0.68f,
                endY = 0.5f,
                colorArgb = activeColorArgb,
                isFilled = true,
                strokeWidthDp = strokeWidthDp,
            )
        }
        commitState(state.copy(shapes = state.shapes + shape))
        selectedShapeId = shape.id
        selectedTextId = null
    }

    fun addEmojiOverlay(emoji: String) {
        val offset = ((state.stickers.size % 4) * 0.04f)
        val item = EditorStickerOverlay(
            emoji = emoji,
            x = (0.5f + offset).coerceAtMost(0.85f),
            y = (0.5f - offset).coerceAtLeast(0.15f),
            sizeFraction = 0.2f,
        )
        commitState(state.copy(stickers = state.stickers + item))
        selectedStickerId = item.id
        selectedTextId = null
        selectedShapeId = null
    }

    fun addStickerOverlay(sticker: NativePersonalSticker) {
        if (!stickerBytesByFileKey.containsKey(sticker.fileKey)) {
            onRequestStickerBytes(sticker.fileKey)
        }
        val offset = ((state.stickers.size % 4) * 0.04f)
        val item = EditorStickerOverlay(
            stickerFileKey = sticker.fileKey,
            stickerLabel = sticker.name,
            x = (0.5f + offset).coerceAtMost(0.85f),
            y = (0.5f - offset).coerceAtLeast(0.15f),
            sizeFraction = 0.28f,
        )
        commitState(state.copy(stickers = state.stickers + item))
        selectedStickerId = item.id
        selectedTextId = null
        selectedShapeId = null
    }

    fun restoreOriginal() {
        val restoredId = if (sourceOriginalBitmap != null && sourceOriginalBitmap !== bitmapStore[0]) {
            registerBitmap(sourceOriginalBitmap.copy(Bitmap.Config.ARGB_8888, false))
        } else {
            0
        }
        commitState(EditorState(bitmapId = restoredId))
        selectedTextId = null
        selectedShapeId = null
        selectedStickerId = null
        textDraft = ""
        activeTool = EditorTool.Select
        resetViewport()
    }

    fun openResultPreview() {
        val base = currentBitmap ?: return
        if (isBusy) return
        isBusy = true
        val snapshot = state
        val sourceMime = input.mimeType
        val stickersSnapshot = decodedStickerBitmaps
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val bmp = ImageEditorEngine.renderComposite(base, snapshot, stickersSnapshot)
                    val (mime, bytes) = ImageEditorEngine.exportBytes(bmp, sourceMime)
                    Triple(bmp, mime, bytes.size)
                }
            }.onSuccess { (bmp, mime, byteSize) ->
                previewBitmap = bmp
                val kb = if (byteSize < 1024 * 1024) "${byteSize / 1024} KB"
                else String.format(Locale.US, "%.2f MB", byteSize / (1024f * 1024f))
                previewSizeInfo = "${bmp.width}×${bmp.height}px • ${mime.substringAfter('/').uppercase()} • $kb"
                previewShowOriginal = false
                previewDialogOpen = true
            }.onFailure { err ->
                errorMessage = err.message ?: "Não foi possível gerar a pré-visualização."
            }
            isBusy = false
        }
    }

    fun confirmExport() {
        val base = currentBitmap ?: return
        if (isBusy) return
        if (!state.isModified) {
            onConfirm(
                input.filename ?: "imagem",
                input.mimeType ?: "image/jpeg",
                sourceBytes,
                input.editingAttachmentFileId,
                false,
            )
            onDismiss()
            return
        }
        isBusy = true
        errorMessage = null
        val snapshot = state
        val sourceMime = input.mimeType
        val stickersSnapshot = decodedStickerBitmaps
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val composite = ImageEditorEngine.renderComposite(base, snapshot, stickersSnapshot)
                    val result = ImageEditorEngine.exportBytes(composite, sourceMime)
                    if (composite !== base && !composite.isRecycled) composite.recycle()
                    result
                }
            }.onSuccess { (outMime, outBytes) ->
                val ext = ImageEditorEngine.outputExtension(outMime)
                val baseName = (input.filename ?: "imagem").substringBeforeLast('.').ifBlank { "imagem" }
                onConfirm("$baseName.$ext", outMime, outBytes, input.editingAttachmentFileId, true)
                onDismiss()
            }.onFailure { err ->
                errorMessage = err.message ?: "Não foi possível preparar a imagem editada."
            }
            isBusy = false
        }
    }

    val selectedText = state.texts.firstOrNull { it.id == selectedTextId }
    val selectedShape = state.shapes.firstOrNull { it.id == selectedShapeId }
    val selectedSticker = state.stickers.firstOrNull { it.id == selectedStickerId }
    val imageAspect = currentBitmap?.let { it.width.toFloat() / max(1, it.height).toFloat() } ?: 1f

    androidx.compose.runtime.LaunchedEffect(stickerCreatorOpen, stickerCutoutShape, stickerWhiteBorder, stickerTolerance, currentBitmap, state) {
        if (!stickerCreatorOpen) return@LaunchedEffect
        val base = currentBitmap ?: return@LaunchedEffect
        val snapshot = state
        val spec = StickerCutoutSpec(
            shape = stickerCutoutShape,
            whiteBorder = stickerWhiteBorder,
            outputSizePx = 512,
            autoTolerance = stickerTolerance,
        )
        val stickersSnap = decodedStickerBitmaps
        val generated = withContext(Dispatchers.Default) {
            runCatching {
                val composite = ImageEditorEngine.renderComposite(base, snapshot, stickersSnap)
                val out = ImageEditorEngine.applyStickerCutout(composite, spec)
                if (composite !== base && !composite.isRecycled) composite.recycle()
                out
            }.getOrNull()
        }
        val prev = stickerPreviewBmp
        stickerPreviewBmp = generated
        if (prev != null && prev !== generated && !prev.isRecycled) prev.recycle()
    }

    // Keep latest state references for pointerInput(Unit) so active gestures never cancel mid-drag
    val latestTool by rememberUpdatedState(activeTool)
    val latestCropRatio by rememberUpdatedState(cropRatio)
    val latestCropRect by rememberUpdatedState(cropRect)
    val latestState by rememberUpdatedState(state)
    val latestBitmap by rememberUpdatedState(currentBitmap)
    val latestScale by rememberUpdatedState(viewportScale)
    val latestOffset by rememberUpdatedState(viewportOffset)
    val latestCanvasSize by rememberUpdatedState(canvasSize)
    val latestColor by rememberUpdatedState(activeColorArgb)
    val latestStrokeW by rememberUpdatedState(strokeWidthDp)
    val latestHighlighter by rememberUpdatedState(isHighlighter)
    val latestBlur by rememberUpdatedState(isBlur)

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        }

        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                // 1. TOP BAR: Back + History (Undo / Redo / Restore) + Preview
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(EditorSurfaceDark)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isBusy,
                        modifier = Modifier.size(40.dp).testTag("composer-image-close"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Cancelar edição", tint = Color.White)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        IconButton(
                            onClick = {
                                history = history.undo()
                                selectedTextId = null
                                selectedShapeId = null
                            },
                            enabled = history.canUndo && !isBusy,
                            modifier = Modifier.size(40.dp).testTag("composer-image-undo"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Undo,
                                contentDescription = "Desfazer",
                                tint = if (history.canUndo) Color.White else Color.Gray.copy(alpha = 0.45f),
                            )
                        }
                        IconButton(
                            onClick = {
                                history = history.redo()
                                selectedTextId = null
                                selectedShapeId = null
                            },
                            enabled = history.canRedo && !isBusy,
                            modifier = Modifier.size(40.dp).testTag("composer-image-redo"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Redo,
                                contentDescription = "Refazer",
                                tint = if (history.canRedo) Color.White else Color.Gray.copy(alpha = 0.45f),
                            )
                        }
                        IconButton(
                            onClick = { restoreOriginal() },
                            enabled = state.isModified && !isBusy,
                            modifier = Modifier.size(40.dp).testTag("composer-image-restore"),
                        ) {
                            Icon(
                                Icons.Outlined.RestartAlt,
                                contentDescription = "Restaurar original",
                                tint = if (state.isModified) EditorAccent else Color.Gray.copy(alpha = 0.45f),
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onSaveAsSticker != null) {
                            IconButton(
                                onClick = { stickerCreatorOpen = true },
                                enabled = currentBitmap != null && !isBusy,
                                modifier = Modifier.size(40.dp).testTag("composer-image-make-sticker"),
                            ) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Criar figurinha", tint = EditorAccent)
                            }
                        }
                        IconButton(
                            onClick = { openResultPreview() },
                            enabled = currentBitmap != null && !isBusy,
                            modifier = Modifier.size(40.dp).testTag("composer-image-preview-btn"),
                        ) {
                            Icon(Icons.Outlined.Visibility, contentDescription = "Pré-visualizar resultado", tint = Color.White)
                        }
                    }
                }

                // 2. CENTRAL INTERACTIVE CANVAS
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black)
                        .onSizeChanged { canvasSize = it }
                        .testTag("composer-image-editor-preview")
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                val bmp0 = latestBitmap ?: return@awaitEachGesture
                                val cw = latestCanvasSize.width.toFloat()
                                val ch = latestCanvasSize.height.toFloat()
                                if (cw <= 0f || ch <= 0f) return@awaitEachGesture

                                val baseRect = ImageEditorEngine.computeBaseImageRect(cw, ch, bmp0.width, bmp0.height)
                                val aspect = bmp0.width.toFloat() / max(1, bmp0.height).toFloat()
                                val startPos = firstDown.position
                                val startNorm = ImageEditorEngine.screenToImageNorm(
                                    screenPos = startPos,
                                    baseRect = baseRect,
                                    viewportScale = latestScale,
                                    viewportOffset = latestOffset,
                                    canvasWidth = cw,
                                    canvasHeight = ch,
                                )

                                var activeCropHandle = EditorCropHandle.NONE
                                var initialCropAtStart = latestCropRect
                                var activeTextId: String? = null
                                var initialTextPos = NormalizedPoint(0.5f, 0.5f)
                                var activeStickerId: String? = null
                                var initialStickerPos = NormalizedPoint(0.5f, 0.5f)
                                var activeShapeId: String? = null
                                var initialShape: EditorShape? = null
                                var activeArrowPart = ArrowDragPart.NONE
                                var strokePoints: MutableList<NormalizedPoint>? = null
                                var stateAtStart = latestState
                                var isPinching = false
                                var moved = false
                                var workingState = latestState

                                when (latestTool) {
                                    EditorTool.Crop -> {
                                        val screenCrop = ImageEditorEngine.cropNormToScreenRect(
                                            latestCropRect, baseRect, latestScale, latestOffset, cw, ch,
                                        )
                                        activeCropHandle = ImageEditorEngine.hitTestCropHandle(startPos, screenCrop, touchRadiusPx)
                                    }
                                    EditorTool.Draw -> {
                                        strokePoints = mutableListOf(startNorm)
                                        liveStroke = EditorStroke(
                                            points = strokePoints.toList(),
                                            colorArgb = latestColor,
                                            strokeWidthDp = latestStrokeW,
                                            isHighlighter = latestHighlighter && !latestBlur,
                                            isBlur = latestBlur,
                                        )
                                    }
                                    else -> {
                                        val hitText = ImageEditorEngine.hitTestText(startNorm, latestState.texts)
                                        if (hitText != null) {
                                            selectedTextId = hitText.id
                                            selectedShapeId = null
                                            selectedStickerId = null
                                            textDraft = hitText.text
                                            activeTextId = hitText.id
                                            initialTextPos = NormalizedPoint(hitText.x, hitText.y)
                                        } else {
                                            val hitSticker = ImageEditorEngine.hitTestSticker(startNorm, latestState.stickers, aspect)
                                            if (hitSticker != null) {
                                                selectedStickerId = hitSticker.id
                                                selectedTextId = null
                                                selectedShapeId = null
                                                activeStickerId = hitSticker.id
                                                initialStickerPos = NormalizedPoint(hitSticker.x, hitSticker.y)
                                            } else {
                                                val hitShape = ImageEditorEngine.hitTestShape(startNorm, latestState.shapes, aspect)
                                                if (hitShape != null) {
                                                    selectedShapeId = hitShape.first.id
                                                    selectedTextId = null
                                                    selectedStickerId = null
                                                    activeColorArgb = hitShape.first.colorArgb
                                                    shapeFilled = hitShape.first.isFilled
                                                    activeShapeId = hitShape.first.id
                                                    initialShape = hitShape.first
                                                    activeArrowPart = hitShape.second
                                                } else {
                                                    selectedTextId = null
                                                    selectedShapeId = null
                                                    selectedStickerId = null
                                                }
                                            }
                                        }
                                    }
                                }

                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }

                                    if (pressedCount >= 2) {
                                        // Multi-touch always switches cleanly to pinch-zoom & pan
                                        if (!isPinching) {
                                            isPinching = true
                                            liveStroke = null
                                            strokePoints = null
                                            activeCropHandle = EditorCropHandle.NONE
                                            activeTextId = null
                                            activeShapeId = null
                                        }
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        val prevScale = viewportScale
                                        val nextScale = (prevScale * zoomChange).coerceIn(EDITOR_MIN_SCALE, EDITOR_MAX_SCALE)
                                        if (nextScale <= 1.005f) {
                                            viewportScale = 1f
                                            viewportOffset = Offset.Zero
                                        } else {
                                            val center = Offset(cw / 2f, ch / 2f)
                                            val eff = if (prevScale > 0f) nextScale / prevScale else 1f
                                            val focal = (centroid - center - viewportOffset) * (1f - eff)
                                            viewportScale = nextScale
                                            viewportOffset = ImageEditorEngine.clampViewportOffset(
                                                viewportOffset + panChange + focal,
                                                nextScale,
                                                cw,
                                                ch,
                                            )
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    } else if (pressedCount == 1 && !isPinching) {
                                        val change = event.changes.firstOrNull { it.pressed } ?: break
                                        val currPos = change.position
                                        val deltaScreen = currPos - startPos
                                        if (deltaScreen.getDistance() > 3f) moved = true
                                        val currNorm = ImageEditorEngine.screenToImageNorm(
                                            currPos, baseRect, viewportScale, viewportOffset, cw, ch,
                                        )
                                        val deltaNormX = currNorm.x - startNorm.x
                                        val deltaNormY = currNorm.y - startNorm.y

                                        when {
                                            activeCropHandle != EditorCropHandle.NONE -> {
                                                cropRect = ImageEditorEngine.dragCropRect(
                                                    initial = initialCropAtStart,
                                                    handle = activeCropHandle,
                                                    deltaNormX = deltaNormX,
                                                    deltaNormY = deltaNormY,
                                                    imageAspect = aspect,
                                                    ratio = latestCropRatio,
                                                )
                                                change.consume()
                                            }
                                            strokePoints != null -> {
                                                val last = strokePoints.last()
                                                if (hypot((currNorm.x - last.x).toDouble(), (currNorm.y - last.y).toDouble()) >= 0.004) {
                                                    strokePoints.add(currNorm)
                                                    liveStroke = liveStroke?.copy(points = strokePoints.toList())
                                                }
                                                change.consume()
                                            }
                                            activeTextId != null -> {
                                                val nx = (initialTextPos.x + deltaNormX).coerceIn(0.03f, 0.97f)
                                                val ny = (initialTextPos.y + deltaNormY).coerceIn(0.03f, 0.97f)
                                                workingState = stateAtStart.copy(
                                                    texts = stateAtStart.texts.map {
                                                        if (it.id == activeTextId) it.copy(x = nx, y = ny) else it
                                                    },
                                                )
                                                history = history.copy(present = workingState)
                                                change.consume()
                                            }
                                            activeStickerId != null -> {
                                                val nx = (initialStickerPos.x + deltaNormX).coerceIn(0.03f, 0.97f)
                                                val ny = (initialStickerPos.y + deltaNormY).coerceIn(0.03f, 0.97f)
                                                workingState = stateAtStart.copy(
                                                    stickers = stateAtStart.stickers.map {
                                                        if (it.id == activeStickerId) it.copy(x = nx, y = ny) else it
                                                    },
                                                )
                                                history = history.copy(present = workingState)
                                                change.consume()
                                            }
                                            activeShapeId != null && initialShape != null -> {
                                                val updated = when {
                                                    initialShape.kind == EditorShapeKind.Arrow && activeArrowPart == ArrowDragPart.TIP ->
                                                        initialShape.copy(endX = currNorm.x, endY = currNorm.y)
                                                    initialShape.kind == EditorShapeKind.Arrow && activeArrowPart == ArrowDragPart.BASE ->
                                                        initialShape.copy(startX = currNorm.x, startY = currNorm.y)
                                                    else -> initialShape.moveBy(deltaNormX, deltaNormY)
                                                }
                                                workingState = stateAtStart.copy(
                                                    shapes = stateAtStart.shapes.map {
                                                        if (it.id == activeShapeId) updated else it
                                                    },
                                                )
                                                history = history.copy(present = workingState)
                                                change.consume()
                                            }
                                            viewportScale > 1.02f -> {
                                                val pan = event.calculatePan()
                                                if (pan != Offset.Zero) {
                                                    viewportOffset = ImageEditorEngine.clampViewportOffset(
                                                        viewportOffset + pan,
                                                        viewportScale,
                                                        cw,
                                                        ch,
                                                    )
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                // Commit stroke / overlay drag into undo history cleanly
                                val finishedStroke = liveStroke
                                if (finishedStroke != null && !isPinching) {
                                    liveStroke = null
                                    commitState(stateAtStart.copy(strokes = stateAtStart.strokes + finishedStroke))
                                } else if (moved && (activeTextId != null || activeStickerId != null || activeShapeId != null) && workingState != stateAtStart) {
                                    // Restore pre-drag present before pushing so Undo reverts the whole drag
                                    history = history.copy(present = stateAtStart).push(workingState)
                                }
                            }
                        },
                ) {
                    val bmp = currentBitmap
                    if (bmp != null) {
                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cw = size.width
                            val ch = size.height
                            val baseRect = ImageEditorEngine.computeBaseImageRect(cw, ch, bmp.width, bmp.height)
                            val tl = ImageEditorEngine.imageNormToScreen(
                                NormalizedPoint(0f, 0f), baseRect, viewportScale, viewportOffset, cw, ch,
                            )
                            val br = ImageEditorEngine.imageNormToScreen(
                                NormalizedPoint(1f, 1f), baseRect, viewportScale, viewportOffset, cw, ch,
                            )
                            val drawnW = (br.x - tl.x).coerceAtLeast(1f)
                            val drawnH = (br.y - tl.y).coerceAtLeast(1f)
                            val minDim = min(drawnW, drawnH)
                            val unitScale = max(1f, minDim / 360f)

                            // Base image
                            drawImage(
                                image = imageBitmap,
                                dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                                dstSize = IntSize(drawnW.roundToInt(), drawnH.roundToInt()),
                            )

                            // Strokes (committed + active live stroke)
                            val allStrokes = if (liveStroke != null) state.strokes + liveStroke!! else state.strokes
                            for (stroke in allStrokes) {
                                if (stroke.points.isEmpty()) continue
                                val path = androidx.compose.ui.graphics.Path()
                                val p0 = ImageEditorEngine.imageNormToScreen(stroke.points.first(), baseRect, viewportScale, viewportOffset, cw, ch)
                                path.moveTo(p0.x, p0.y)
                                if (stroke.points.size == 1) {
                                    path.lineTo(p0.x + 1f, p0.y + 1f)
                                } else {
                                    for (i in 1 until stroke.points.size) {
                                        val pt = ImageEditorEngine.imageNormToScreen(stroke.points[i], baseRect, viewportScale, viewportOffset, cw, ch)
                                        path.lineTo(pt.x, pt.y)
                                    }
                                }
                                drawPath(
                                    path = path,
                                    color = if (stroke.isBlur) {
                                        Color(0xAA9E9E9E)
                                    } else {
                                        Color(stroke.colorArgb).copy(alpha = if (stroke.isHighlighter) 0.42f else 1f)
                                    },
                                    style = Stroke(
                                        width = max(
                                            2f,
                                            stroke.strokeWidthDp * unitScale * when {
                                                stroke.isBlur -> 3.0f
                                                stroke.isHighlighter -> 2.2f
                                                else -> 1f
                                            },
                                        ),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                        pathEffect = if (stroke.isBlur) PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) else null,
                                    ),
                                )
                            }

                            // Interactive shapes
                            for (shape in state.shapes) {
                                val selected = shape.id == selectedShapeId
                                val shapeColor = Color(shape.colorArgb)
                                val strokePx = max(2f, shape.strokeWidthDp * unitScale)
                                when (shape.kind) {
                                    EditorShapeKind.Circle -> {
                                        val c = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.startX, shape.startY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        val e = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.endX, shape.endY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        val rad = max(strokePx * 2f, hypot((e.x - c.x).toDouble(), (e.y - c.y).toDouble()).toFloat())
                                        if (shape.isFilled) drawCircle(shapeColor, rad, c)
                                        else drawCircle(shapeColor, rad, c, style = Stroke(width = strokePx))
                                        if (selected) drawCircle(Color.White.copy(alpha = 0.85f), rad + 6.dp.toPx(), c, style = Stroke(width = 2.dp.toPx()))
                                    }
                                    EditorShapeKind.Rectangle -> {
                                        val sTl = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.minX, shape.minY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        val sBr = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.maxX, shape.maxY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        val sz = Size((sBr.x - sTl.x).coerceAtLeast(8f), (sBr.y - sTl.y).coerceAtLeast(8f))
                                        if (shape.isFilled) drawRect(shapeColor, sTl, sz)
                                        else drawRect(shapeColor, sTl, sz, style = Stroke(width = strokePx))
                                        if (selected) {
                                            drawRect(
                                                Color.White.copy(alpha = 0.85f),
                                                Offset(sTl.x - 5.dp.toPx(), sTl.y - 5.dp.toPx()),
                                                Size(sz.width + 10.dp.toPx(), sz.height + 10.dp.toPx()),
                                                style = Stroke(width = 2.dp.toPx()),
                                            )
                                        }
                                    }
                                    EditorShapeKind.Arrow -> {
                                        val s = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.startX, shape.startY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        val e = ImageEditorEngine.imageNormToScreen(NormalizedPoint(shape.endX, shape.endY), baseRect, viewportScale, viewportOffset, cw, ch)
                                        drawLine(shapeColor, s, e, strokeWidth = strokePx * 1.25f, cap = StrokeCap.Round)
                                        val angle = atan2((e.y - s.y).toDouble(), (e.x - s.x).toDouble())
                                        val headLen = max(18f, strokePx * 4.2f)
                                        val p1 = Offset((e.x - headLen * cos(angle - Math.PI / 6.0)).toFloat(), (e.y - headLen * sin(angle - Math.PI / 6.0)).toFloat())
                                        val p2 = Offset((e.x - headLen * cos(angle + Math.PI / 6.0)).toFloat(), (e.y - headLen * sin(angle + Math.PI / 6.0)).toFloat())
                                        val hp = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(e.x, e.y)
                                            lineTo(p1.x, p1.y)
                                            lineTo(p2.x, p2.y)
                                            close()
                                        }
                                        drawPath(hp, color = shapeColor)
                                        if (selected) {
                                            drawCircle(Color.White, 13.dp.toPx(), e, style = Stroke(width = 2.dp.toPx()))
                                            drawCircle(EditorSuccess, 5.dp.toPx(), e)
                                            drawCircle(Color.White.copy(alpha = 0.9f), 8.dp.toPx(), s, style = Stroke(width = 2.dp.toPx()))
                                        }
                                    }
                                }
                            }

                            // Sticker & Emoji overlays + Text overlays (drawn via nativeCanvas for exact parity with exported bitmap)
                            drawIntoCanvas { drawCanvas ->
                                val native = drawCanvas.nativeCanvas
                                for (item in state.stickers) {
                                    val pos = ImageEditorEngine.imageNormToScreen(NormalizedPoint(item.x, item.y), baseRect, viewportScale, viewportOffset, cw, ch)
                                    val basePx = max(24f, minDim * item.sizeFraction)
                                    native.save()
                                    native.translate(pos.x, pos.y)
                                    if (item.rotationDeg != 0f) native.rotate(item.rotationDeg)
                                    if (item.scale != 1f) native.scale(item.scale, item.scale)
                                    val half = basePx / 2f
                                    if (!item.emoji.isNullOrEmpty()) {
                                        val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                            textSize = basePx
                                            textAlign = Paint.Align.CENTER
                                            color = android.graphics.Color.WHITE
                                        }
                                        val fm = emojiPaint.fontMetrics
                                        val shift = -(fm.ascent + fm.descent) / 2f
                                        native.drawText(item.emoji, 0f, shift, emojiPaint)
                                    } else if (!item.stickerFileKey.isNullOrEmpty()) {
                                        val sBmp = decodedStickerBitmaps[item.stickerFileKey]
                                        if (sBmp != null && !sBmp.isRecycled) {
                                            val sAspect = sBmp.width.toFloat() / max(1, sBmp.height).toFloat()
                                            val dw = if (sAspect >= 1f) basePx else basePx * sAspect
                                            val dh = if (sAspect >= 1f) basePx / sAspect else basePx
                                            native.drawBitmap(
                                                sBmp,
                                                null,
                                                RectF(-dw / 2f, -dh / 2f, dw / 2f, dh / 2f),
                                                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                                            )
                                        }
                                    }
                                    if (item.id == selectedStickerId) {
                                        val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                            style = Paint.Style.STROKE
                                            strokeWidth = 2.dp.toPx()
                                            color = android.graphics.Color.CYAN
                                        }
                                        val pad = 4.dp.toPx()
                                        native.drawRect(-half - pad, -half - pad, half + pad, half + pad, selPaint)
                                    }
                                    native.restore()
                                }
                                for (item in state.texts) {
                                    val txt = item.text.trim()
                                    if (txt.isEmpty()) continue
                                    val pos = ImageEditorEngine.imageNormToScreen(NormalizedPoint(item.x, item.y), baseRect, viewportScale, viewportOffset, cw, ch)
                                    val fontPx = max(14f, item.fontSizeSp * unitScale)
                                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                        typeface = Typeface.create(Typeface.SANS_SERIF, if (item.bold) Typeface.BOLD else Typeface.NORMAL)
                                        textSize = fontPx
                                        textAlign = Paint.Align.CENTER
                                        color = item.colorArgb
                                    }
                                    val lines = txt.split("\n").take(6)
                                    val lineH = fontPx * 1.22f
                                    val maxW = lines.maxOf { fillPaint.measureText(it) }.coerceAtLeast(fontPx)
                                    val boxH = lines.size * lineH
                                    val padX = fontPx * 0.42f
                                    val padY = fontPx * 0.22f

                                    native.save()
                                    native.translate(pos.x, pos.y)
                                    if (item.rotationDeg != 0f) native.rotate(item.rotationDeg)
                                    if (item.scale != 1f) native.scale(item.scale, item.scale)

                                    val boxRect = RectF(-maxW / 2f - padX, -boxH / 2f - padY, maxW / 2f + padX, boxH / 2f + padY)
                                    item.backgroundColorArgb?.let { bg ->
                                        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg }
                                        native.drawRoundRect(boxRect, min(14f * unitScale, boxRect.height() / 3f), min(14f * unitScale, boxRect.height() / 3f), bgPaint)
                                    }
                                    val strokePaint = item.outlineColorArgb?.let { outline ->
                                        Paint(fillPaint).apply {
                                            style = Paint.Style.STROKE
                                            strokeWidth = max(2f, fontPx * 0.14f)
                                            strokeJoin = Paint.Join.ROUND
                                            color = outline
                                        }
                                    }
                                    val fm = fillPaint.fontMetrics
                                    val shift = -(fm.ascent + fm.descent) / 2f
                                    lines.forEachIndexed { idx, line ->
                                        val ly = -boxH / 2f + lineH * (idx + 0.5f) + shift
                                        strokePaint?.let { native.drawText(line, 0f, ly, it) }
                                        native.drawText(line, 0f, ly, fillPaint)
                                    }
                                    if (item.id == selectedTextId) {
                                        val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                            style = Paint.Style.STROKE
                                            strokeWidth = 2.dp.toPx()
                                            color = android.graphics.Color.WHITE
                                        }
                                        val pad = 4.dp.toPx()
                                        native.drawRect(boxRect.left - pad, boxRect.top - pad, boxRect.right + pad, boxRect.bottom + pad, selPaint)
                                    }
                                    native.restore()
                                }
                            }

                            // Crop overlay: dimmed outside + white frame + rule-of-thirds grid + 8 cyan handles
                            if (activeTool == EditorTool.Crop) {
                                val r = ImageEditorEngine.cropNormToScreenRect(cropRect, baseRect, viewportScale, viewportOffset, cw, ch)
                                val scrim = Color.Black.copy(alpha = 0.62f)
                                drawRect(scrim, Offset(0f, 0f), Size(cw, r.top.coerceAtLeast(0f)))
                                drawRect(scrim, Offset(0f, r.bottom), Size(cw, (ch - r.bottom).coerceAtLeast(0f)))
                                drawRect(scrim, Offset(0f, r.top), Size(r.left.coerceAtLeast(0f), r.height()))
                                drawRect(scrim, Offset(r.right, r.top), Size((cw - r.right).coerceAtLeast(0f), r.height()))

                                drawRect(Color.White, Offset(r.left, r.top), Size(r.width(), r.height()), style = Stroke(width = 2.dp.toPx()))

                                val gridColor = Color.White.copy(alpha = 0.4f)
                                val gridW = 1.dp.toPx()
                                drawLine(gridColor, Offset(r.left + r.width() / 3f, r.top), Offset(r.left + r.width() / 3f, r.bottom), gridW)
                                drawLine(gridColor, Offset(r.left + 2f * r.width() / 3f, r.top), Offset(r.left + 2f * r.width() / 3f, r.bottom), gridW)
                                drawLine(gridColor, Offset(r.left, r.top + r.height() / 3f), Offset(r.right, r.top + r.height() / 3f), gridW)
                                drawLine(gridColor, Offset(r.left, r.top + 2f * r.height() / 3f), Offset(r.right, r.top + 2f * r.height() / 3f), gridW)

                                val cLen = 22.dp.toPx()
                                val cStroke = 4.dp.toPx()
                                // Corners
                                drawLine(EditorAccent, Offset(r.left, r.top), Offset(r.left + cLen, r.top), cStroke)
                                drawLine(EditorAccent, Offset(r.left, r.top), Offset(r.left, r.top + cLen), cStroke)
                                drawLine(EditorAccent, Offset(r.right, r.top), Offset(r.right - cLen, r.top), cStroke)
                                drawLine(EditorAccent, Offset(r.right, r.top), Offset(r.right, r.top + cLen), cStroke)
                                drawLine(EditorAccent, Offset(r.left, r.bottom), Offset(r.left + cLen, r.bottom), cStroke)
                                drawLine(EditorAccent, Offset(r.left, r.bottom), Offset(r.left, r.bottom - cLen), cStroke)
                                drawLine(EditorAccent, Offset(r.right, r.bottom), Offset(r.right - cLen, r.bottom), cStroke)
                                drawLine(EditorAccent, Offset(r.right, r.bottom), Offset(r.right, r.bottom - cLen), cStroke)
                                // Edge mid handles
                                val midLen = 14.dp.toPx()
                                val midX = (r.left + r.right) / 2f
                                val midY = (r.top + r.bottom) / 2f
                                drawLine(EditorAccent, Offset(midX - midLen, r.top), Offset(midX + midLen, r.top), cStroke)
                                drawLine(EditorAccent, Offset(midX - midLen, r.bottom), Offset(midX + midLen, r.bottom), cStroke)
                                drawLine(EditorAccent, Offset(r.left, midY - midLen), Offset(r.left, midY + midLen), cStroke)
                                drawLine(EditorAccent, Offset(r.right, midY - midLen), Offset(r.right, midY + midLen), cStroke)
                            }
                        }

                        if (viewportScale > 1.05f) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.Black.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 10.dp)
                                    .clickable { resetViewport() },
                            ) {
                                Text(
                                    String.format(Locale.US, "%.1fx • Resetar zoom", viewportScale),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    } else {
                        Text(errorMessage ?: "Não foi possível abrir esta imagem.", color = Color.White)
                    }

                    if (isBusy) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = EditorAccent)
                        }
                    }
                }

                // 3. ERROR STRIP
                errorMessage?.let { err ->
                    Text(
                        text = err,
                        color = Pwa.Primary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(EditorSurfaceDark)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }

                // 4. CONTEXTUAL TOOL CONTROLS
                Surface(color = EditorSurfaceDark, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (activeTool) {
                            EditorTool.Crop -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    EditorCropRatio.entries.forEach { ratio ->
                                        val selected = cropRatio == ratio
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (selected) EditorAccent else Color.White.copy(alpha = 0.12f),
                                            modifier = Modifier
                                                .testTag("composer-image-crop-ratio-${ratio.name.lowercase()}")
                                                .clickable {
                                                    cropRatio = ratio
                                                    currentBitmap?.let { bmp ->
                                                        cropRect = ImageEditorEngine.initialCropRect(bmp.width, bmp.height, ratio)
                                                    }
                                                },
                                        ) {
                                            Text(
                                                ratio.label,
                                                color = if (selected) Color.Black else Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { activeTool = EditorTool.Select }) {
                                        Icon(Icons.Outlined.Close, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Cancelar", color = Color.LightGray)
                                    }
                                    Button(
                                        onClick = { applyCrop() },
                                        colors = ButtonDefaults.buttonColors(containerColor = EditorSuccess, contentColor = Color.Black),
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier.testTag("composer-image-crop-apply"),
                                    ) {
                                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Aplicar corte", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }

                            EditorTool.Transform -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    EditorActionChip("↺ -90°", Icons.AutoMirrored.Outlined.RotateLeft, "composer-image-rotate-left") {
                                        applyBitmapOp { ImageEditorEngine.rotateBitmap(it, -90f) }
                                    }
                                    EditorActionChip("↻ +90°", Icons.AutoMirrored.Outlined.RotateRight, "composer-image-rotate") {
                                        applyBitmapOp { ImageEditorEngine.rotateBitmap(it, 90f) }
                                    }
                                    EditorActionChip("Espelhar H", Icons.Outlined.SwapHoriz, "composer-image-flip-h") {
                                        applyBitmapOp { ImageEditorEngine.flipBitmap(it, horizontal = true, vertical = false) }
                                    }
                                    EditorActionChip("Espelhar V", Icons.Outlined.SwapVert, "composer-image-flip-v") {
                                        applyBitmapOp { ImageEditorEngine.flipBitmap(it, horizontal = false, vertical = true) }
                                    }
                                }
                            }

                            EditorTool.Text -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = textDraft,
                                        onValueChange = { addOrUpdateText(it) },
                                        label = { Text("Texto na imagem", color = Color.LightGray) },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            focusedBorderColor = EditorAccent,
                                            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                                        ),
                                        modifier = Modifier.weight(1f).testTag("composer-image-text"),
                                    )
                                    OutlinedButton(
                                        onClick = { addNewTextItem() },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.testTag("composer-image-text-add"),
                                    ) {
                                        Text("+ Novo", color = Color.White, fontSize = 12.sp)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val t = selectedText
                                    if (t != null) {
                                        EditorToggleChip("Negrito", t.bold) {
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(bold = !it.bold) else it }))
                                        }
                                        EditorToggleChip("Contorno", t.outlineColorArgb != null) {
                                            val next = if (t.outlineColorArgb == null) 0xFF000000.toInt() else null
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(outlineColorArgb = next) else it }))
                                        }
                                        EditorToggleChip("Fundo", t.backgroundColorArgb != null) {
                                            val next = if (t.backgroundColorArgb == null) 0xCC000000.toInt() else null
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(backgroundColorArgb = next) else it }))
                                        }
                                        EditorToggleChip("A-", false) {
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(fontSizeSp = (it.fontSizeSp - 4f).coerceAtLeast(16f)) else it }))
                                        }
                                        EditorToggleChip("A+", false) {
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(fontSizeSp = (it.fontSizeSp + 4f).coerceAtMost(64f)) else it }))
                                        }
                                        EditorToggleChip("Excluir", false, tint = Pwa.Primary) {
                                            commitState(state.copy(texts = state.texts.filterNot { it.id == t.id }))
                                            selectedTextId = null
                                            textDraft = ""
                                        }
                                    }
                                    EditorColorRow(selectedArgb = t?.colorArgb ?: activeColorArgb) { col ->
                                        activeColorArgb = col
                                        if (t != null) {
                                            commitState(state.copy(texts = state.texts.map { if (it.id == t.id) it.copy(colorArgb = col) else it }))
                                        }
                                    }
                                }
                            }

                            EditorTool.Shapes -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    EditorActionChip("Círculo", Icons.Outlined.Circle, "composer-image-shape-circle") { addShape(EditorShapeKind.Circle) }
                                    EditorActionChip("Retângulo", Icons.Outlined.Square, "composer-image-shape-rect") { addShape(EditorShapeKind.Rectangle) }
                                    EditorActionChip("Seta", Icons.AutoMirrored.Outlined.TrendingFlat, "composer-image-shape-arrow") { addShape(EditorShapeKind.Arrow) }
                                    EditorToggleChip(
                                        label = if (shapeFilled) "Preenchido" else "Contorno",
                                        active = shapeFilled,
                                        tag = "composer-image-shape-fill-toggle",
                                    ) {
                                        shapeFilled = !shapeFilled
                                        selectedShape?.let { sel ->
                                            commitState(state.copy(shapes = state.shapes.map { if (it.id == sel.id) it.copy(isFilled = shapeFilled) else it }))
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    EditorColorRow(selectedArgb = selectedShape?.colorArgb ?: activeColorArgb) { col ->
                                        activeColorArgb = col
                                        selectedShape?.let { sel ->
                                            commitState(state.copy(shapes = state.shapes.map { if (it.id == sel.id) it.copy(colorArgb = col) else it }))
                                        }
                                    }
                                    val selArrow = selectedShape?.takeIf { it.kind == EditorShapeKind.Arrow }
                                    if (selArrow != null) {
                                        EditorToggleChip("-15°", false) {
                                            val rot = selArrow.rotatedArrow(-15f, imageAspect)
                                            commitState(state.copy(shapes = state.shapes.map { if (it.id == selArrow.id) rot else it }))
                                        }
                                        EditorToggleChip("+15°", false) {
                                            val rot = selArrow.rotatedArrow(15f, imageAspect)
                                            commitState(state.copy(shapes = state.shapes.map { if (it.id == selArrow.id) rot else it }))
                                        }
                                        EditorToggleChip("180°", false) {
                                            val rot = selArrow.rotatedArrow(180f, imageAspect)
                                            commitState(state.copy(shapes = state.shapes.map { if (it.id == selArrow.id) rot else it }))
                                        }
                                    }
                                    selectedShape?.let { sel ->
                                        EditorToggleChip("Excluir", false, tint = Pwa.Primary) {
                                            commitState(state.copy(shapes = state.shapes.filterNot { it.id == sel.id }))
                                            selectedShapeId = null
                                        }
                                    }
                                }
                            }

                            EditorTool.Draw -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    EditorToggleChip("Caneta", !isHighlighter && !isBlur) { isHighlighter = false; isBlur = false }
                                    EditorToggleChip("Marca-texto", isHighlighter && !isBlur) { isHighlighter = true; isBlur = false }
                                    EditorToggleChip("Desfoque", isBlur, tag = "composer-image-draw-blur") { isBlur = true; isHighlighter = false }
                                    listOf(3f to "Fino", 6f to "Médio", 11f to "Grosso").forEach { (w, label) ->
                                        EditorToggleChip(label, strokeWidthDp == w) { strokeWidthDp = w }
                                    }
                                    if (state.strokes.isNotEmpty()) {
                                        EditorToggleChip("Apagar último", false, tint = Pwa.Primary) {
                                            commitState(state.copy(strokes = state.strokes.dropLast(1)))
                                        }
                                    }
                                }
                                if (!isBlur) {
                                    EditorColorRow(selectedArgb = activeColorArgb) { activeColorArgb = it }
                                } else {
                                    Text("Deslize sobre rostos ou dados sensíveis para pixelizar ao exportar.", color = Color.LightGray, fontSize = 11.sp)
                                }
                            }

                            EditorTool.Stickers -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    EDITOR_QUICK_EMOJIS.forEach { emoji ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color.White.copy(alpha = 0.12f),
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { addEmojiOverlay(emoji) }
                                                .testTag("composer-image-emoji-$emoji"),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(emoji, fontSize = 18.sp)
                                            }
                                        }
                                    }
                                }
                                if (personalStickers.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        personalStickers.forEach { st ->
                                            val sBmp = decodedStickerBitmaps[st.fileKey]
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = Color.White.copy(alpha = 0.14f),
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { addStickerOverlay(st) },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    if (sBmp != null) {
                                                        Image(
                                                            bitmap = sBmp.asImageBitmap(),
                                                            contentDescription = st.name,
                                                            contentScale = ContentScale.Fit,
                                                            modifier = Modifier.fillMaxSize().padding(3.dp),
                                                        )
                                                    } else {
                                                        onRequestStickerBytes(st.fileKey)
                                                        Text("★", color = Color.White, fontSize = 14.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                selectedSticker?.let { sel ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        EditorToggleChip("Menor", false) {
                                            commitState(state.copy(stickers = state.stickers.map { if (it.id == sel.id) it.copy(scale = (it.scale - 0.15f).coerceAtLeast(0.4f)) else it }))
                                        }
                                        EditorToggleChip("Maior", false) {
                                            commitState(state.copy(stickers = state.stickers.map { if (it.id == sel.id) it.copy(scale = (it.scale + 0.15f).coerceAtMost(3f)) else it }))
                                        }
                                        EditorToggleChip("-15°", false) {
                                            commitState(state.copy(stickers = state.stickers.map { if (it.id == sel.id) it.copy(rotationDeg = it.rotationDeg - 15f) else it }))
                                        }
                                        EditorToggleChip("+15°", false) {
                                            commitState(state.copy(stickers = state.stickers.map { if (it.id == sel.id) it.copy(rotationDeg = it.rotationDeg + 15f) else it }))
                                        }
                                        EditorToggleChip("Excluir", false, tint = Pwa.Primary) {
                                            commitState(state.copy(stickers = state.stickers.filterNot { it.id == sel.id }))
                                            selectedStickerId = null
                                        }
                                    }
                                }
                            }

                            EditorTool.Select -> {
                                Text(
                                    text = when {
                                        selectedText != null -> "Arraste o texto ou toque em Texto para editar estilo."
                                        selectedShape != null -> "Arraste a forma (ou ponta da seta) para reposicionar."
                                        else -> "Pinça para zoom • Escolha uma ferramenta abaixo para editar."
                                    },
                                    color = Color.LightGray,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // 5. MAIN 5-TOOL DOCK
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EditorDockItem("Recortar", Icons.Outlined.Crop, activeTool == EditorTool.Crop, "composer-image-crop") {
                                if (activeTool == EditorTool.Crop) activeTool = EditorTool.Select else openCropMode()
                            }
                            EditorDockItem("Girar", Icons.Outlined.Flip, activeTool == EditorTool.Transform, "composer-image-transform") {
                                activeTool = if (activeTool == EditorTool.Transform) EditorTool.Select else EditorTool.Transform
                            }
                            EditorDockItem("Texto", Icons.Outlined.TextFields, activeTool == EditorTool.Text, "composer-image-tool-text") {
                                activeTool = if (activeTool == EditorTool.Text) EditorTool.Select else EditorTool.Text
                            }
                            EditorDockItem("Formas", Icons.Outlined.ShapeLine, activeTool == EditorTool.Shapes, "composer-image-tool-shapes") {
                                activeTool = if (activeTool == EditorTool.Shapes) EditorTool.Select else EditorTool.Shapes
                            }
                            EditorDockItem("Desenhar", Icons.Outlined.Brush, activeTool == EditorTool.Draw, "composer-image-tool-draw") {
                                activeTool = if (activeTool == EditorTool.Draw) EditorTool.Select else EditorTool.Draw
                            }
                            EditorDockItem("Emojis", Icons.Outlined.EmojiEmotions, activeTool == EditorTool.Stickers, "composer-image-tool-stickers") {
                                activeTool = if (activeTool == EditorTool.Stickers) EditorTool.Select else EditorTool.Stickers
                            }
                        }

                        // 6. BOTTOM ACTION BAR (Original / Usar imagem)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onConfirm(
                                        input.filename ?: "imagem",
                                        input.mimeType ?: "image/jpeg",
                                        restoreBytes,
                                        input.editingAttachmentFileId,
                                        false,
                                    )
                                    onDismiss()
                                },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp).testTag("composer-image-use-original"),
                            ) {
                                Text("Original", color = Color.White, maxLines = 1)
                            }
                            Button(
                                onClick = { confirmExport() },
                                enabled = !isBusy && currentBitmap != null,
                                colors = ButtonDefaults.buttonColors(containerColor = EditorSuccess, contentColor = Color.Black),
                                modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp).testTag("composer-image-confirm"),
                            ) {
                                Text("Usar imagem", fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    // Inline Sticker Creator Dialog (cutout auto-background / shapes + white border -> 512x512 PNG)
    if (stickerCreatorOpen && onSaveAsSticker != null) {
        Dialog(
            onDismissRequest = { if (!stickerSaving) stickerCreatorOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.95f).testTag("sticker-creator-dialog"),
                shape = RoundedCornerShape(18.dp),
                color = EditorSurfaceDark,
                contentColor = Color.White,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Transformar em figurinha", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { if (!stickerSaving) stickerCreatorOpen = false }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Fechar", tint = Color.White)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        ComposerImageCheckerboard(Modifier.fillMaxSize()) {
                            val bmp = stickerPreviewBmp
                            if (bmp != null && !bmp.isRecycled) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Prévia da figurinha",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().padding(10.dp),
                                )
                            } else {
                                CircularProgressIndicator(color = EditorAccent)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StickerCutoutShape.entries.forEach { shape ->
                            EditorToggleChip(shape.label, stickerCutoutShape == shape) {
                                stickerCutoutShape = shape
                            }
                        }
                        EditorToggleChip("Borda branca", stickerWhiteBorder) {
                            stickerWhiteBorder = !stickerWhiteBorder
                        }
                    }

                    if (stickerCutoutShape == StickerCutoutShape.AutoBackground) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Tolerância: $stickerTolerance", fontSize = 12.sp, color = Color.LightGray, modifier = Modifier.weight(1f))
                            EditorToggleChip("-", false) { stickerTolerance = (stickerTolerance - 8).coerceAtLeast(10) }
                            EditorToggleChip("+", false) { stickerTolerance = (stickerTolerance + 8).coerceAtMost(110) }
                        }
                    }

                    OutlinedTextField(
                        value = stickerName,
                        onValueChange = { stickerName = it.take(80) },
                        label = { Text("Nome da figurinha", color = Color.LightGray) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = EditorAccent,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = stickerCategory,
                        onValueChange = { stickerCategory = it.take(40) },
                        label = { Text("Categoria", color = Color.LightGray) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = EditorAccent,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { stickerCreatorOpen = false },
                            enabled = !stickerSaving,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Voltar", color = Color.White)
                        }
                        Button(
                            onClick = {
                                val bmp = stickerPreviewBmp ?: return@Button
                                stickerSaving = true
                                scope.launch {
                                    val encoded = withContext(Dispatchers.Default) {
                                        runCatching {
                                            ByteArrayOutputStream().use { out ->
                                                check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
                                                out.toByteArray()
                                            }
                                        }
                                    }
                                    encoded.onSuccess { pngBytes ->
                                        onSaveAsSticker(
                                            stickerName.trim().ifBlank { "Figurinha" },
                                            stickerCategory.trim().ifBlank { "geral" },
                                            pngBytes,
                                            stickerCutoutShape != StickerCutoutShape.None,
                                        ) { res ->
                                            stickerSaving = false
                                            res.onSuccess {
                                                stickerCreatorOpen = false
                                                if (openStickerCreatorInitially) onDismiss()
                                            }.onFailure { err ->
                                                errorMessage = err.message ?: "Erro ao salvar figurinha."
                                            }
                                        }
                                    }.onFailure { err ->
                                        stickerSaving = false
                                        errorMessage = err.message ?: "Erro ao gerar PNG da figurinha."
                                    }
                                }
                            },
                            enabled = !stickerSaving && stickerPreviewBmp != null,
                            colors = ButtonDefaults.buttonColors(containerColor = EditorSuccess, contentColor = Color.Black),
                            modifier = Modifier.weight(1f).testTag("sticker-creator-save-btn"),
                        ) {
                            Text(if (stickerSaving) "Salvando…" else "Salvar figurinha", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    // Fullscreen Clean Result Preview (Antes / Depois)
    val pBmp = previewBitmap
    if (previewDialogOpen && pBmp != null) {
        Dialog(
            onDismissRequest = { previewDialogOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
                Column(
                    modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pré-visualização", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(previewSizeInfo, style = MaterialTheme.typography.bodySmall, color = Color.LightGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (sourceOriginalBitmap != null) {
                            OutlinedButton(
                                onClick = { previewShowOriginal = !previewShowOriginal },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(if (previewShowOriginal) "Ver Editada" else "Antes/Depois", color = Color.White, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        TextButton(
                            onClick = { previewDialogOpen = false },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text("Fechar", color = Color.White, maxLines = 1)
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val shown = if (previewShowOriginal && sourceOriginalBitmap != null) sourceOriginalBitmap else pBmp
                        Image(
                            bitmap = shown.asImageBitmap(),
                            contentDescription = "Pré-visualização final",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorDockItem(
    label: String,
    icon: ImageVector,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag(tag),
    ) {
        Surface(
            shape = CircleShape,
            color = if (active) EditorAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.1f),
            border = if (active) BorderStroke(1.dp, EditorAccent) else null,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, tint = if (active) EditorAccent else Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(label, color = if (active) EditorAccent else Color.White, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun EditorActionChip(
    label: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            Text(label, color = Color.White, fontSize = 12.sp)
        }
    }
}

@Composable
private fun EditorToggleChip(
    label: String,
    active: Boolean,
    tag: String? = null,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (active) EditorSuccess else Color.White.copy(alpha = 0.12f),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .let { if (tag != null) it.testTag(tag) else it },
    ) {
        Text(
            label,
            color = if (active) Color.Black else tint,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun EditorColorRow(selectedArgb: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        EDITOR_COLORS.forEach { argb ->
            val selected = argb == selectedArgb
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) EditorAccent else Color.White.copy(alpha = 0.35f),
                        shape = CircleShape,
                    )
                    .clickable { onPick(argb) },
            )
        }
    }
}

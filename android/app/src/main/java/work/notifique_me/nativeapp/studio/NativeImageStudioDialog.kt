@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import work.notifique_me.nativeapp.Pwa
import work.notifique_me.nativeapp.PwaFlowRow
import work.notifique_me.nativeapp.PwaOutlineButton
import work.notifique_me.nativeapp.PwaPrimaryButton
import work.notifique_me.nativeapp.PwaTextButton
import work.notifique_me.nativeapp.auth.NativeAdminAttachment
import work.notifique_me.nativeapp.auth.NativePersonalSticker
import work.notifique_me.nativeapp.auth.NativeStickersUiState
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class NativeStudioInitialInput(
    val initialBytes: ByteArray? = null,
    val originalBytes: ByteArray? = null,
    val filename: String? = null,
    val mimeType: String? = null,
    val editingAttachmentFileId: Long? = null,
    val initialMode: StudioMode = StudioMode.Photo,
)

private enum class NativeStudioTab(val label: String) {
    Base("Base"),
    Crop("Recorte"),
    Adjust("Filtros"),
    Text("Texto"),
    Draw("Desenho"),
    Stickers("Figurinhas"),
    Layers("Camadas"),
    Export("Exportar"),
}

private const val MAX_STUDIO_IMPORT_BYTES = 20L * 1024 * 1024

private fun readStudioUriBounded(context: Context, uri: Uri): Triple<String, String, ByteArray> {
    val allowed = setOf("image/jpeg", "image/png", "image/webp", "image/gif")
    val providerMime = context.contentResolver.getType(uri)?.substringBefore(';')?.lowercase()
    val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
    val mime = providerMime?.takeIf { it in allowed }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.lowercase()?.takeIf { it in allowed }
        ?: error("Selecione uma imagem válida (PNG, JPG, WebP ou GIF).")
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }?.takeIf { it.isNotBlank() } ?: "imagem.png"

    val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_STUDIO_IMPORT_BYTES) error("Imagem acima de 20 MB.")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: error("Não foi possível ler a imagem selecionada.")
    if (bytes.isEmpty()) error("Arquivo vazio.")
    return Triple(name, mime, bytes)
}

@Composable
internal fun CheckerboardBox(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier, contentAlignment = contentAlignment) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cell = 10.dp.toPx()
            val cols = (size.width / cell).toInt() + 1
            val rows = (size.height / cell).toInt() + 1
            drawRect(Color(0xFF1F2430))
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    if ((r + c) % 2 == 0) {
                        drawRect(
                            color = Color(0xFF2E3648),
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
            }
        }
        content()
    }
}

@Composable
internal fun NativeImageStudioDialog(
    input: NativeStudioInitialInput,
    stickersState: NativeStickersUiState,
    onRefreshStickers: () -> Unit,
    onLoadStickerBytes: (String) -> Unit,
    onCreateSticker: (name: String, category: String, mimeType: String, bytes: ByteArray, hasTransparency: Boolean, onDone: (Result<NativePersonalSticker>) -> Unit) -> Unit,
    onRenameSticker: (Long, String) -> Unit,
    onDeleteSticker: (Long) -> Unit,
    onPrepareStickerAttachment: (NativePersonalSticker, (Result<NativeAdminAttachment>) -> Unit) -> Unit,
    onAttachExported: (filename: String, mimeType: String, bytes: ByteArray, replaceFileId: Long?, isSticker: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val bitmapCache = remember { mutableStateMapOf<String, Bitmap>() }
    var history by remember(input) { mutableStateOf(StudioHistoryState(present = initialStudioDocument(input.initialMode))) }
    val doc = history.present
    var liveDoc by remember { mutableStateOf<StudioDocumentState?>(null) }
    val activeDoc = liveDoc ?: doc

    var activeTab by remember(input) {
        mutableStateOf(
            when {
                input.initialMode == StudioMode.Sticker -> NativeStudioTab.Stickers
                input.initialBytes != null -> NativeStudioTab.Adjust
                else -> NativeStudioTab.Base
            },
        )
    }
    var selectedLayerId by remember { mutableStateOf<String?>(null) }
    var drawTool by remember { mutableStateOf(StudioDrawTool.Pen) }
    var drawColorArgb by remember { mutableIntStateOf(0xFFEF4444.toInt()) }
    var drawSize by remember { mutableFloatStateOf(10f) }
    var drawOpacity by remember { mutableFloatStateOf(1f) }
    var drawActive by remember { mutableStateOf(false) }
    var eyedropperActive by remember { mutableStateOf(false) }

    var newTextDraft by remember { mutableStateOf("Oferta especial") }
    var stickerName by remember(input) {
        mutableStateOf(input.filename?.substringBeforeLast('.')?.take(80)?.ifBlank { "Figurinha" } ?: "Minha figurinha")
    }
    var stickerCategory by remember { mutableStateOf("geral") }
    var stickerSearch by remember { mutableStateOf("") }
    var renamingSticker by remember { mutableStateOf<NativePersonalSticker?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var replaceExisting by remember(input) { mutableStateOf(input.editingAttachmentFileId != null) }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var canvasBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    var errorBanner by remember { mutableStateOf<String?>(null) }

    var fullPreviewOpen by remember { mutableStateOf(false) }
    var fullPreviewBefore by remember { mutableStateOf(false) }
    var fullPreviewMeta by remember { mutableStateOf<Pair<Bitmap, String>?>(null) }

    fun commit(transform: (StudioDocumentState) -> StudioDocumentState) {
        history = history.push(transform(history.present))
    }

    // Load initial image & preserved original on open
    LaunchedEffect(input) {
        onRefreshStickers()
        val initialBytes = input.initialBytes
        val origBytes = input.originalBytes ?: initialBytes
        if (initialBytes != null) {
            val loaded = withContext(Dispatchers.IO) {
                val mainBmp = NativeImageStudioEngine.decodeBoundedBitmap(initialBytes)
                val origBmp = if (origBytes != null && !origBytes.contentEquals(initialBytes)) {
                    NativeImageStudioEngine.decodeBoundedBitmap(origBytes)
                } else {
                    mainBmp
                }
                mainBmp to origBmp
            }
            val (mainBmp, origBmp) = loaded
            if (mainBmp != null) {
                val baseKey = "base-initial-${UUID.randomUUID()}"
                val origKey = if (origBmp != null && origBmp !== mainBmp) "orig-${UUID.randomUUID()}" else baseKey
                bitmapCache[baseKey] = mainBmp
                if (origBmp != null && origKey != baseKey) bitmapCache[origKey] = origBmp
                val baseDoc = initialStudioDocument(input.initialMode).copy(
                    baseAssetKey = baseKey,
                    originalAssetKey = origKey,
                    baseWidth = mainBmp.width,
                    baseHeight = mainBmp.height,
                    customWidth = if (input.initialMode == StudioMode.Sticker) 512 else mainBmp.width,
                    customHeight = if (input.initialMode == StudioMode.Sticker) 512 else mainBmp.height,
                )
                history = StudioHistoryState(present = baseDoc)
            }
        }
    }

    // Populate sticker thumbnails into bitmapCache whenever bytes arrive
    LaunchedEffect(stickersState.bytesByFileKey) {
        stickersState.bytesByFileKey.forEach { (key, bytes) ->
            val assetKey = "sticker:$key"
            if (!bitmapCache.containsKey(assetKey)) {
                val bmp = withContext(Dispatchers.IO) { NativeImageStudioEngine.decodeBoundedBitmap(bytes, 512) }
                if (bmp != null) bitmapCache[assetKey] = bmp
            }
        }
    }

    // Re-render preview bitmap whenever activeDoc or cache changes
    LaunchedEffect(activeDoc, bitmapCache.size, selectedLayerId, drawActive) {
        val snapshot = bitmapCache.toMap()
        val rendered = withContext(Dispatchers.Default) {
            NativeImageStudioEngine.renderDocument(
                doc = activeDoc,
                bitmapsByKey = snapshot,
                previewMaxSide = 640,
                selectedLayerId = if (drawActive) null else selectedLayerId,
            )
        }
        val old = previewBitmap
        previewBitmap = rendered
        if (old != null && old !== rendered && !old.isRecycled) {
            // Let GC handle safely after composition detaches; avoid recycling while DrawFrame still uses it.
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            bitmapCache.clear()
        }
    }

    val basePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (name, _, bytes) = readStudioUriBounded(context, uri)
                    val bmp = NativeImageStudioEngine.decodeBoundedBitmap(bytes)
                        ?: error("Não foi possível decodificar a imagem.")
                    name to bmp
                }
            }.onSuccess { (name, bmp) ->
                val key = "base-${UUID.randomUUID()}"
                bitmapCache[key] = bmp
                stickerName = name.substringBeforeLast('.').take(80).ifBlank { "Figurinha" }
                commit { prev ->
                    prev.copy(
                        baseAssetKey = key,
                        originalAssetKey = prev.originalAssetKey ?: key,
                        baseWidth = bmp.width,
                        baseHeight = bmp.height,
                        customWidth = if (prev.mode == StudioMode.Sticker) 512 else bmp.width,
                        customHeight = if (prev.mode == StudioMode.Sticker) 512 else bmp.height,
                        crop = if (prev.mode == StudioMode.Sticker) computeCropBoundsForAspect(bmp.width, bmp.height, StudioAspectRatio.Square) else StudioCropRect(),
                        rotation90 = 0,
                        fineRotation = 0f,
                        flipH = false,
                        flipV = false,
                    )
                }
                feedbackBanner = "Imagem importada ($name)"
                errorBanner = null
            }.onFailure { err ->
                errorBanner = err.message ?: "Falha ao importar imagem."
            }
        }
    }

    val overlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (doc.layers.size >= STUDIO_MAX_LAYERS) {
            errorBanner = "Limite de $STUDIO_MAX_LAYERS camadas atingido."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (name, _, bytes) = readStudioUriBounded(context, uri)
                    val bmp = NativeImageStudioEngine.decodeBoundedBitmap(bytes, 1024)
                        ?: error("Não foi possível decodificar a camada.")
                    name to bmp
                }
            }.onSuccess { (name, bmp) ->
                val assetKey = "layer-${UUID.randomUUID()}"
                bitmapCache[assetKey] = bmp
                val layer = StudioLayer.ImageLayer(
                    id = "img-${UUID.randomUUID().toString().take(8)}",
                    name = name.take(36),
                    assetKey = assetKey,
                )
                commit { it.copy(layers = it.layers + layer) }
                selectedLayerId = layer.id
                activeTab = NativeStudioTab.Layers
                feedbackBanner = "Camada adicionada"
                errorBanner = null
            }.onFailure { err ->
                errorBanner = err.message ?: "Falha ao adicionar camada."
            }
        }
    }

    val (outW, outH) = computeStudioCanvasSize(doc)
    val selectedLayer = doc.layers.firstOrNull { it.id == selectedLayerId }

    fun updateSelectedLayer(transform: (StudioLayer) -> StudioLayer) {
        val id = selectedLayerId ?: return
        commit { prev ->
            prev.copy(layers = prev.layers.map { if (it.id == id) transform(it) else it })
        }
    }

    fun runExport(
        targetDoc: StudioDocumentState = doc,
        overrideFormat: StudioExportFormat? = null,
        label: String,
        onReady: (ByteArray, Bitmap, StudioExportFormat) -> Unit,
    ) {
        if (targetDoc.baseAssetKey == null && targetDoc.layers.isEmpty() && targetDoc.strokes.isEmpty()) {
            errorBanner = "Adicione ou importe uma imagem, texto, figurinha ou desenho primeiro."
            return
        }
        busyMessage = label
        errorBanner = null
        scope.launch {
            try {
                val fmt = overrideFormat ?: targetDoc.exportFormat
                val snapshot = bitmapCache.toMap()
                val (bmp, bytes) = withContext(Dispatchers.Default) {
                    val rendered = NativeImageStudioEngine.renderDocument(
                        doc = targetDoc,
                        bitmapsByKey = snapshot,
                        forceOpaqueBg = fmt == StudioExportFormat.Jpeg,
                    )
                    val encoded = NativeImageStudioEngine.exportBitmap(rendered, fmt, targetDoc.exportQuality)
                    rendered to encoded
                }
                busyMessage = null
                onReady(bytes, bmp, fmt)
            } catch (err: Exception) {
                busyMessage = null
                errorBanner = err.message ?: "Falha ao processar imagem."
            }
        }
    }

    Dialog(
        onDismissRequest = { if (busyMessage == null) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("native-image-studio"),
            color = Pwa.Background,
            contentColor = Pwa.Foreground,
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Keep the editing controls visible on short portrait and landscape displays.
                // The canvas remains interactive but yields vertical space before the tool panel is clipped.
                val studioStageMaxHeight = (maxHeight * 0.30f).coerceIn(88.dp, 280.dp)
                val studioStageMinHeight = minOf(132.dp, studioStageMaxHeight * 0.55f)
                val isCompactWidth = maxWidth < 540.dp
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top Studio Header Bar
                    Column(
                        modifier = Modifier.fillMaxWidth().background(Pwa.Card).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isCompactWidth) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Estúdio Visual", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                TextButton(onClick = onDismiss, enabled = busyMessage == null) { Text("Fechar") }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PwaOutlineButton("Desfazer", onClick = { history = history.undo() }, enabled = history.canUndo && busyMessage == null)
                                PwaOutlineButton("Refazer", onClick = { history = history.redo() }, enabled = history.canRedo && busyMessage == null)
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Estúdio Visual", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PwaOutlineButton("Desfazer", onClick = { history = history.undo() }, enabled = history.canUndo && busyMessage == null)
                                    PwaOutlineButton("Refazer", onClick = { history = history.redo() }, enabled = history.canRedo && busyMessage == null)
                                    TextButton(onClick = onDismiss, enabled = busyMessage == null) { Text("Fechar") }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PwaOutlineButton("Prévia", enabled = busyMessage == null, onClick = {
                                runExport(label = "Gerando pré-visualização…") { bytes, bmp, fmt ->
                                    val kb = if (bytes.size < 1024 * 1024) "${bytes.size / 1024} KB" else String.format("%.2f MB", bytes.size / (1024f * 1024f))
                                    fullPreviewMeta = bmp to "${bmp.width}×${bmp.height}px • ${fmt.label} • $kb"
                                    fullPreviewBefore = false
                                    fullPreviewOpen = true
                                }
                            })
                            PwaPrimaryButton("Anexar", enabled = busyMessage == null, onClick = {
                                runExport(label = "Exportando e enviando…") { bytes, _, fmt ->
                                    val baseName = if (doc.mode == StudioMode.Sticker) stickerName.trim().ifBlank { "figurinha" }
                                    else (input.filename?.substringBeforeLast('.') ?: "estudio-imagem") + "-editada"
                                    val cleanName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80) + "." + fmt.ext
                                    onAttachExported(
                                        cleanName,
                                        fmt.mimeType,
                                        bytes,
                                        if (replaceExisting) input.editingAttachmentFileId else null,
                                        doc.mode == StudioMode.Sticker,
                                    )
                                    onDismiss()
                                }
                            })
                        }
                    }
                    HorizontalDivider(color = Pwa.Border)

                    // One vertical scroll region keeps canvas, modes, tabs, and tools reachable on short viewports.
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .testTag("studio-content-scroll"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StudioMode.entries.forEach { mode ->
                                val selected = doc.mode == mode
                                if (selected) {
                                    PwaPrimaryButton(mode.label, onClick = {})
                                } else {
                                    PwaOutlineButton(mode.label, onClick = {
                                        commit { prev ->
                                            prev.copy(
                                                mode = mode,
                                                transparentBackground = mode == StudioMode.Sticker || mode == StudioMode.Compose || prev.transparentBackground,
                                                resizePreset = if (mode == StudioMode.Sticker) StudioResizePreset.Sticker else if (prev.resizePreset == StudioResizePreset.Sticker) StudioResizePreset.Original else prev.resizePreset,
                                                aspectRatio = if (mode == StudioMode.Sticker) StudioAspectRatio.Square else prev.aspectRatio,
                                                crop = if (mode == StudioMode.Sticker && prev.baseAssetKey != null) computeCropBoundsForAspect(prev.baseWidth, prev.baseHeight, StudioAspectRatio.Square) else prev.crop,
                                                stickerBorderWidth = if (mode == StudioMode.Sticker && prev.stickerBorderWidth == 0) 8 else prev.stickerBorderWidth,
                                                stickerShadow = if (mode == StudioMode.Sticker) true else prev.stickerShadow,
                                                exportFormat = if (mode == StudioMode.Sticker) StudioExportFormat.Png else prev.exportFormat,
                                            )
                                        }
                                        if (mode == StudioMode.Sticker) activeTab = NativeStudioTab.Stickers
                                        if (mode == StudioMode.Compose) activeTab = NativeStudioTab.Layers
                                    })
                                }
                            }
                        }
                        // Interactive Canvas Stage
                        Column(
                            modifier = Modifier.fillMaxWidth().background(Color(0xFF0A0D12)).padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val stageRatio = (outW.toFloat() / max(1, outH).toFloat()).coerceIn(0.65f, 1.8f)
                            CheckerboardBox(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = studioStageMinHeight, max = studioStageMaxHeight)
                                    .aspectRatio(stageRatio, matchHeightConstraintsFirst = true)
                                    .testTag("studio-canvas-stage")
                                    .border(1.dp, Pwa.Border)
                                    .onSizeChanged { canvasBoxSize = it }
                                    .pointerInput(eyedropperActive, previewBitmap) {
                                        if (!eyedropperActive) return@pointerInput
                                        detectTapGestures { offset ->
                                            val bmp = previewBitmap ?: return@detectTapGestures
                                            if (canvasBoxSize.width > 0 && canvasBoxSize.height > 0) {
                                                val px = ((offset.x / canvasBoxSize.width) * bmp.width).roundToInt().coerceIn(0, bmp.width - 1)
                                                val py = ((offset.y / canvasBoxSize.height) * bmp.height).roundToInt().coerceIn(0, bmp.height - 1)
                                                val sampled = bmp.getPixel(px, py)
                                                commit { it.copy(bgRemoveEnabled = true, bgRemoveColorArgb = sampled, transparentBackground = true) }
                                                eyedropperActive = false
                                                feedbackBanner = "Cor de fundo capturada!"
                                            }
                                        }
                                    }
                                    .pointerInput(drawActive, drawTool, drawColorArgb, drawSize, drawOpacity, selectedLayerId, doc) {
                                        var strokePoints = mutableListOf<StudioPoint>()
                                        var strokeId = ""
                                        var dragLayerId: String? = null
                                        var dragOrigX = 0.5f
                                        var dragOrigY = 0.5f
                                        var dragStartNx = 0.5f
                                        var dragStartNy = 0.5f
                                        var dragSnapshot: StudioDocumentState? = null

                                        detectDragGestures(
                                            onDragStart = { start ->
                                                if (canvasBoxSize.width <= 0 || canvasBoxSize.height <= 0) return@detectDragGestures
                                                val nx = (start.x / canvasBoxSize.width).coerceIn(0f, 1f)
                                                val ny = (start.y / canvasBoxSize.height).coerceIn(0f, 1f)
                                                if (drawActive) {
                                                    strokeId = "str-${UUID.randomUUID().toString().take(8)}"
                                                    strokePoints = mutableListOf(StudioPoint(nx, ny))
                                                    val stroke = StudioStroke(strokeId, drawTool, drawColorArgb, drawSize, drawOpacity, strokePoints.toList())
                                                    liveDoc = doc.copy(strokes = doc.strokes + stroke)
                                                } else {
                                                    val hit = doc.layers.lastOrNull { l ->
                                                        l.visible && !l.locked && hypot((nx - l.x).toDouble(), (ny - l.y).toDouble()) <= 0.20 * max(0.6f, l.scale)
                                                    } ?: doc.layers.firstOrNull { it.id == selectedLayerId && it.visible && !it.locked }
                                                    if (hit != null) {
                                                        selectedLayerId = hit.id
                                                        dragLayerId = hit.id
                                                        dragOrigX = hit.x
                                                        dragOrigY = hit.y
                                                        dragStartNx = nx
                                                        dragStartNy = ny
                                                        dragSnapshot = doc
                                                    }
                                                }
                                            },
                                            onDrag = { change, _ ->
                                                if (canvasBoxSize.width <= 0 || canvasBoxSize.height <= 0) return@detectDragGestures
                                                val nx = (change.position.x / canvasBoxSize.width).coerceIn(0f, 1f)
                                                val ny = (change.position.y / canvasBoxSize.height).coerceIn(0f, 1f)
                                                if (drawActive && strokeId.isNotEmpty()) {
                                                    strokePoints.add(StudioPoint(nx, ny))
                                                    val stroke = StudioStroke(strokeId, drawTool, drawColorArgb, drawSize, drawOpacity, strokePoints.toList())
                                                    liveDoc = doc.copy(strokes = doc.strokes + stroke)
                                                } else {
                                                    val lid = dragLayerId
                                                    val snap = dragSnapshot
                                                    if (lid != null && snap != null) {
                                                        val nextX = (dragOrigX + (nx - dragStartNx)).coerceIn(0.02f, 0.98f)
                                                        val nextY = (dragOrigY + (ny - dragStartNy)).coerceIn(0.02f, 0.98f)
                                                        liveDoc = snap.copy(
                                                            layers = snap.layers.map { l -> if (l.id == lid) l.withTransform(x = nextX, y = nextY) else l },
                                                        )
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                val pending = liveDoc
                                                liveDoc = null
                                                strokeId = ""
                                                dragLayerId = null
                                                dragSnapshot = null
                                                if (pending != null) {
                                                    commit { pending.copy(strokes = pending.strokes.takeLast(STUDIO_MAX_STROKES)) }
                                                }
                                            },
                                            onDragCancel = {
                                                liveDoc = null
                                                strokeId = ""
                                                dragLayerId = null
                                                dragSnapshot = null
                                            },
                                        )
                                    },
                            ) {
                                val bmp = previewBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Canvas do Estúdio Visual",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize().testTag("studio-canvas-preview"),
                                    )
                                } else {
                                    Text("Importe uma foto ou comece a compor", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                                }
                            }

                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${outW}×${outH}px • ${doc.exportFormat.label} • " +
                                    (if (eyedropperActive) "Toque na foto para escolher a cor do fundo"
                                    else if (drawActive) "Desenho ativo: ${drawTool.label}"
                                    else if (selectedLayer != null) "Arraste no canvas: ${selectedLayer.name}"
                                    else if (doc.transparentBackground && doc.exportFormat != StudioExportFormat.Jpeg) "Fundo transparente"
                                    else "Fundo opaco"),
                                style = MaterialTheme.typography.labelSmall,
                                color = Pwa.MutedForeground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Status / Busy / Error feedback strip
                        busyMessage?.let { msg ->
                            Row(
                                modifier = Modifier.fillMaxWidth().background(Pwa.Card).padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(msg, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        errorBanner?.let { err ->
                            Text(
                                err,
                                color = Pwa.Primary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().background(Pwa.Card).padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                        feedbackBanner?.let { ok ->
                            Text(
                                ok,
                                color = Color(0xFF4ADE80),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().background(Pwa.Card).padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }

                        // Tool Tab Strip
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Pwa.Card)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            NativeStudioTab.entries.forEach { tab ->
                                val selected = activeTab == tab
                                val tabMod = Modifier.testTag("studio-tab-${tab.name.lowercase()}")
                                if (selected) {
                                    PwaPrimaryButton(tab.label, onClick = {}, modifier = tabMod)
                                } else {
                                    PwaOutlineButton(tab.label, modifier = tabMod, onClick = {
                                        activeTab = tab
                                        if (tab == NativeStudioTab.Draw) drawActive = true
                                        else if (tab != NativeStudioTab.Stickers) drawActive = false
                                    })
                                }
                            }
                        }
                        HorizontalDivider(color = Pwa.Border)

                        // Single Vertical Scroll Tool Content (guaranteed no nested scroll crashes)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("studio-tool-panel")
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (activeTab) {
                                NativeStudioTab.Base -> {
                                    PwaFlowRow {
                                        PwaPrimaryButton("Importar foto", onClick = { basePicker.launch(arrayOf("image/*")) })
                                        PwaOutlineButton("Adicionar camada", onClick = { overlayPicker.launch(arrayOf("image/*")) })
                                    }
                                    if (doc.originalAssetKey != null) {
                                        PwaOutlineButton("Restaurar imagem original (preservada)", onClick = {
                                            commit { prev ->
                                                prev.copy(
                                                    baseAssetKey = prev.originalAssetKey,
                                                    crop = StudioCropRect(),
                                                    aspectRatio = StudioAspectRatio.Free,
                                                    rotation90 = 0,
                                                    fineRotation = 0f,
                                                    flipH = false,
                                                    flipV = false,
                                                    filter = StudioFilterId.Original,
                                                    adjustments = StudioAdjustments(),
                                                    cutoutShape = StudioCutoutShape.None,
                                                    bgRemoveEnabled = false,
                                                    stickerBorderWidth = 0,
                                                    stickerShadow = false,
                                                    layers = emptyList(),
                                                    strokes = emptyList(),
                                                )
                                            }
                                            selectedLayerId = null
                                            feedbackBanner = "Original restaurado"
                                        })
                                    }
                                    Text("Fundo da composição", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        if (doc.transparentBackground) PwaPrimaryButton("Transparente", onClick = {})
                                        else PwaOutlineButton("Transparente", onClick = {
                                            commit { it.copy(transparentBackground = true, exportFormat = if (it.exportFormat == StudioExportFormat.Jpeg) StudioExportFormat.Png else it.exportFormat) }
                                        })
                                        if (!doc.transparentBackground) PwaPrimaryButton("Cor sólida", onClick = {})
                                        else PwaOutlineButton("Cor sólida", onClick = { commit { it.copy(transparentBackground = false) } })
                                    }
                                    if (!doc.transparentBackground) {
                                        ColorSwatchRow(selectedArgb = doc.canvasBgColorArgb) { hex ->
                                            commit { it.copy(canvasBgColorArgb = hex) }
                                        }
                                    }
                                    if (doc.baseAssetKey != null) {
                                        PwaTextButton("Limpar foto base (tela em branco)", onClick = {
                                            commit { it.copy(baseAssetKey = null) }
                                        })
                                    }
                                }

                                NativeStudioTab.Crop -> {
                                    Text("Rotação e espelhamento", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        PwaOutlineButton("↺ -90°", onClick = { commit { it.copy(rotation90 = (it.rotation90 + 270) % 360) } })
                                        PwaOutlineButton("↻ +90°", onClick = { commit { it.copy(rotation90 = (it.rotation90 + 90) % 360) } })
                                        if (doc.flipH) PwaPrimaryButton("Espelhar H", onClick = { commit { it.copy(flipH = false) } })
                                        else PwaOutlineButton("Espelhar H", onClick = { commit { it.copy(flipH = true) } })
                                        if (doc.flipV) PwaPrimaryButton("Espelhar V", onClick = { commit { it.copy(flipV = false) } })
                                        else PwaOutlineButton("Espelhar V", onClick = { commit { it.copy(flipV = true) } })
                                    }
                                    LabeledSlider("Ângulo livre (${doc.fineRotation.roundToInt()}°)", doc.fineRotation, -180f..180f) { v ->
                                        commit { it.copy(fineRotation = v.roundToInt().toFloat()) }
                                    }

                                    Text("Proporção e recorte", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        StudioAspectRatio.entries.forEach { ar ->
                                            val onSelect = {
                                                val swapped = doc.rotation90 == 90 || doc.rotation90 == 270
                                                val w = if (swapped) doc.baseHeight else doc.baseWidth
                                                val h = if (swapped) doc.baseWidth else doc.baseHeight
                                                commit { it.copy(aspectRatio = ar, crop = computeCropBoundsForAspect(w, h, ar)) }
                                            }
                                            if (doc.aspectRatio == ar) PwaPrimaryButton(ar.label, onClick = onSelect)
                                            else PwaOutlineButton(ar.label, onClick = onSelect)
                                        }
                                    }
                                    LabeledSlider("Largura recorte (${(doc.crop.width * 100).roundToInt()}%)", doc.crop.width, 0.2f..1f) { w ->
                                        commit { it.copy(aspectRatio = StudioAspectRatio.Free, crop = it.crop.copy(width = w, x = min(it.crop.x, 1f - w))) }
                                    }
                                    LabeledSlider("Altura recorte (${(doc.crop.height * 100).roundToInt()}%)", doc.crop.height, 0.2f..1f) { h ->
                                        commit { it.copy(aspectRatio = StudioAspectRatio.Free, crop = it.crop.copy(height = h, y = min(it.crop.y, 1f - h))) }
                                    }
                                    LabeledSlider("Deslocar X (${(doc.crop.x * 100).roundToInt()}%)", doc.crop.x, 0f..max(0.01f, 1f - doc.crop.width)) { x ->
                                        commit { it.copy(crop = it.crop.copy(x = x.coerceIn(0f, 1f - it.crop.width))) }
                                    }
                                    LabeledSlider("Deslocar Y (${(doc.crop.y * 100).roundToInt()}%)", doc.crop.y, 0f..max(0.01f, 1f - doc.crop.height)) { y ->
                                        commit { it.copy(crop = it.crop.copy(y = y.coerceIn(0f, 1f - it.crop.height))) }
                                    }

                                    Text("Redimensionar saída", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        StudioResizePreset.entries.forEach { preset ->
                                            if (doc.resizePreset == preset) PwaPrimaryButton(preset.label, onClick = {})
                                            else PwaOutlineButton(preset.label, onClick = { commit { it.copy(resizePreset = preset) } })
                                        }
                                    }
                                    if (doc.resizePreset == StudioResizePreset.Custom) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = doc.customWidth.toString(),
                                                onValueChange = { txt -> txt.toIntOrNull()?.let { w -> commit { it.copy(customWidth = w.coerceIn(64, 2048)) } } },
                                                label = { Text("Largura px") },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OutlinedTextField(
                                                value = doc.customHeight.toString(),
                                                onValueChange = { txt -> txt.toIntOrNull()?.let { h -> commit { it.copy(customHeight = h.coerceIn(64, 2048)) } } },
                                                label = { Text("Altura px") },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }

                                NativeStudioTab.Adjust -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Filtros", style = MaterialTheme.typography.titleSmall)
                                        PwaTextButton("Resetar", onClick = {
                                            commit { it.copy(filter = StudioFilterId.Original, adjustments = StudioAdjustments()) }
                                        })
                                    }
                                    PwaFlowRow {
                                        StudioFilterId.entries.forEach { filter ->
                                            if (doc.filter == filter) PwaPrimaryButton(filter.label, onClick = {})
                                            else PwaOutlineButton(filter.label, onClick = { commit { it.copy(filter = filter) } })
                                        }
                                    }
                                    Text("Ajustes finos", style = MaterialTheme.typography.titleSmall)
                                    LabeledSlider("Brilho (${doc.adjustments.brightness})", doc.adjustments.brightness.toFloat(), -100f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(brightness = v.roundToInt())) }
                                    }
                                    LabeledSlider("Contraste (${doc.adjustments.contrast})", doc.adjustments.contrast.toFloat(), -100f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(contrast = v.roundToInt())) }
                                    }
                                    LabeledSlider("Saturação (${doc.adjustments.saturation})", doc.adjustments.saturation.toFloat(), -100f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(saturation = v.roundToInt())) }
                                    }
                                    LabeledSlider("Temperatura (${doc.adjustments.warmth})", doc.adjustments.warmth.toFloat(), -100f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(warmth = v.roundToInt())) }
                                    }
                                    LabeledSlider("Nitidez (${doc.adjustments.sharpness})", doc.adjustments.sharpness.toFloat(), 0f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(sharpness = v.roundToInt())) }
                                    }
                                    LabeledSlider("Desfoque (${doc.adjustments.blur})", doc.adjustments.blur.toFloat(), 0f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(blur = v.roundToInt())) }
                                    }
                                    LabeledSlider("Opacidade (${doc.adjustments.opacity}%)", doc.adjustments.opacity.toFloat(), 10f..100f) { v ->
                                        commit { it.copy(adjustments = it.adjustments.copy(opacity = v.roundToInt())) }
                                    }
                                }

                                NativeStudioTab.Text -> {
                                    val addTextLayer = {
                                        if (doc.layers.size >= STUDIO_MAX_LAYERS) {
                                            errorBanner = "Limite de $STUDIO_MAX_LAYERS camadas atingido."
                                        } else {
                                            val txt = newTextDraft.trim().ifBlank { "Novo texto" }
                                            val layer = StudioLayer.TextLayer(
                                                id = "txt-${UUID.randomUUID().toString().take(8)}",
                                                name = txt.take(24),
                                                text = txt,
                                            )
                                            commit { it.copy(layers = it.layers + layer) }
                                            selectedLayerId = layer.id
                                            drawActive = false
                                        }
                                    }
                                    // A 320dp, o OutlinedTextField mantém uma largura intrínseca
                                    // que empurrava "Adicionar" para fora da viewport quando ambos
                                    // eram colocados na mesma Row. O layout adapta-se à largura real
                                    // do diálogo, não à largura nominal da página hospedeira.
                                    BoxWithConstraints(modifier = Modifier.fillMaxWidth().testTag("studio-text-tools-panel")) {
                                        if (maxWidth < 420.dp) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                // Primary action comes first so it remains reachable without
                                                // scrolling past the input on short-height devices.
                                                PwaPrimaryButton(
                                                    "Adicionar",
                                                    onClick = addTextLayer,
                                                    modifier = Modifier.fillMaxWidth().testTag("studio-add-text-button"),
                                                )
                                                OutlinedTextField(
                                                    value = newTextDraft,
                                                    onValueChange = { newTextDraft = it },
                                                    label = { Text("Texto") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        } else {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                PwaPrimaryButton(
                                                    "Adicionar",
                                                    onClick = addTextLayer,
                                                    modifier = Modifier.testTag("studio-add-text-button"),
                                                )
                                                OutlinedTextField(
                                                    value = newTextDraft,
                                                    onValueChange = { newTextDraft = it },
                                                    label = { Text("Texto") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                    val textLayer = selectedLayer as? StudioLayer.TextLayer
                                    if (textLayer != null) {
                                        OutlinedTextField(
                                            value = textLayer.text,
                                            onValueChange = { v ->
                                                updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(text = v, name = v.take(24).ifBlank { "Texto" }) else l }
                                            },
                                            label = { Text("Editar texto selecionado") },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        PwaFlowRow {
                                            StudioFontFamily.entries.forEach { fam ->
                                                val click = { updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(fontFamily = fam) else l } }
                                                if (textLayer.fontFamily == fam) PwaPrimaryButton(fam.label, onClick = click)
                                                else PwaOutlineButton(fam.label, onClick = click)
                                            }
                                            val toggleBold = { updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(bold = !l.bold) else l } }
                                            if (textLayer.bold) PwaPrimaryButton("Negrito", onClick = toggleBold)
                                            else PwaOutlineButton("Negrito", onClick = toggleBold)
                                            val toggleBg = { updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(bgColorArgb = if (l.bgColorArgb == null) 0xFFEF4444.toInt() else null) else l } }
                                            if (textLayer.bgColorArgb != null) PwaPrimaryButton("Fundo ativo", onClick = toggleBg)
                                            else PwaOutlineButton("Sem fundo", onClick = toggleBg)
                                        }
                                        LabeledSlider("Tamanho (${textLayer.fontSize.roundToInt()}px)", textLayer.fontSize, 16f..96f) { s ->
                                            updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(fontSize = s) else l }
                                        }
                                        Text("Cor do texto", style = MaterialTheme.typography.labelSmall)
                                        ColorSwatchRow(textLayer.colorArgb) { col ->
                                            updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(colorArgb = col) else l }
                                        }
                                        if (textLayer.bgColorArgb != null) {
                                            Text("Cor do fundo", style = MaterialTheme.typography.labelSmall)
                                            ColorSwatchRow(textLayer.bgColorArgb) { col ->
                                                updateSelectedLayer { l -> if (l is StudioLayer.TextLayer) l.copy(bgColorArgb = col) else l }
                                            }
                                        }
                                    } else {
                                        Text("Adicione um texto ou toque em uma camada de texto no canvas para editar.", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                                    }
                                }

                                NativeStudioTab.Draw -> {
                                    PwaFlowRow {
                                        if (drawActive) PwaPrimaryButton("Pincel ativo", onClick = { drawActive = false })
                                        else PwaOutlineButton("Ativar pincel", onClick = { drawActive = true })
                                        StudioDrawTool.entries.forEach { tool ->
                                            val click = { drawTool = tool; drawActive = true }
                                            if (drawTool == tool) PwaPrimaryButton(tool.label, onClick = click)
                                            else PwaOutlineButton(tool.label, onClick = click)
                                        }
                                    }
                                    if (drawTool != StudioDrawTool.Eraser) {
                                        ColorSwatchRow(drawColorArgb) { drawColorArgb = it }
                                    }
                                    LabeledSlider("Espessura (${drawSize.roundToInt()}px)", drawSize, 2f..40f) { drawSize = it }
                                    LabeledSlider("Opacidade (${(drawOpacity * 100).roundToInt()}%)", drawOpacity, 0.15f..1f) { drawOpacity = it }
                                    PwaFlowRow {
                                        PwaOutlineButton("Apagar último traço", enabled = doc.strokes.isNotEmpty(), onClick = {
                                            commit { it.copy(strokes = it.strokes.dropLast(1)) }
                                        })
                                        TextButton(enabled = doc.strokes.isNotEmpty(), onClick = {
                                            commit { it.copy(strokes = emptyList()) }
                                        }) { Text("Limpar traços (${doc.strokes.size})") }
                                    }
                                }

                                NativeStudioTab.Stickers -> {
                                    Text("Criar / Editar figurinha (512×512 PNG transparente)", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        StudioCutoutShape.entries.forEach { shape ->
                                            val click = { commit { it.copy(cutoutShape = shape, transparentBackground = true) } }
                                            if (doc.cutoutShape == shape) PwaPrimaryButton(shape.label, onClick = click)
                                            else PwaOutlineButton(shape.label, onClick = click)
                                        }
                                    }
                                    PwaFlowRow {
                                        val toggleBgRemove = {
                                            if (!doc.bgRemoveEnabled) {
                                                val base = doc.baseAssetKey?.let { bitmapCache[it] }
                                                val sampled = if (base != null) NativeImageStudioEngine.sampleCornerColor(base) else 0xFFFFFFFF.toInt()
                                                commit { it.copy(bgRemoveEnabled = true, bgRemoveColorArgb = sampled, transparentBackground = true) }
                                            } else {
                                                commit { it.copy(bgRemoveEnabled = false) }
                                            }
                                        }
                                        if (doc.bgRemoveEnabled) PwaPrimaryButton("Fundo removido", onClick = toggleBgRemove)
                                        else PwaOutlineButton("Remover fundo", onClick = toggleBgRemove)
                                        if (doc.bgRemoveEnabled) {
                                            if (eyedropperActive) PwaPrimaryButton("Toque na foto…", onClick = { eyedropperActive = false })
                                            else PwaOutlineButton("Capturar cor", onClick = { eyedropperActive = true; drawActive = false })
                                        }
                                        PwaOutlineButton("Borracha", onClick = { drawTool = StudioDrawTool.Eraser; drawActive = true })
                                    }
                                    if (doc.bgRemoveEnabled) {
                                        LabeledSlider("Tolerância fundo (${doc.bgRemoveTolerance}%)", doc.bgRemoveTolerance.toFloat(), 5f..85f) { t ->
                                            commit { it.copy(bgRemoveTolerance = t.roundToInt()) }
                                        }
                                    }
                                    LabeledSlider("Borda da figurinha (${doc.stickerBorderWidth}px)", doc.stickerBorderWidth.toFloat(), 0f..24f) { b ->
                                        commit { it.copy(stickerBorderWidth = b.roundToInt()) }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ColorSwatchRow(doc.stickerBorderColorArgb) { col -> commit { it.copy(stickerBorderColorArgb = col) } }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = doc.stickerShadow, onCheckedChange = { s -> commit { it.copy(stickerShadow = s) } })
                                        Text("Sombra na figurinha", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = stickerName,
                                            onValueChange = { stickerName = it },
                                            label = { Text("Nome") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                        OutlinedTextField(
                                            value = stickerCategory,
                                            onValueChange = { stickerCategory = it },
                                            label = { Text("Categoria") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    PwaPrimaryButton(
                                        if (stickersState.busy) "Salvando figurinha…" else "Salvar na minha coleção",
                                        enabled = busyMessage == null && !stickersState.busy,
                                        onClick = {
                                            val stickerDoc = doc.copy(
                                                mode = StudioMode.Sticker,
                                                resizePreset = StudioResizePreset.Sticker,
                                                transparentBackground = true,
                                                exportFormat = if (doc.exportFormat == StudioExportFormat.Webp) StudioExportFormat.Webp else StudioExportFormat.Png,
                                            )
                                            runExport(targetDoc = stickerDoc, overrideFormat = stickerDoc.exportFormat, label = "Salvando figurinha…") { bytes, _, fmt ->
                                                onCreateSticker(
                                                    stickerName.trim().ifBlank { "Figurinha" },
                                                    stickerCategory.trim().ifBlank { "geral" },
                                                    fmt.mimeType,
                                                    bytes,
                                                    true,
                                                ) { res ->
                                                    res.onSuccess { feedbackBanner = "Figurinha \"${it.name}\" sincronizada!" }
                                                        .onFailure { errorBanner = it.message ?: "Falha ao salvar figurinha." }
                                                }
                                            }
                                        },
                                    )

                                    HorizontalDivider(color = Pwa.Border)
                                    Text("Selos rápidos", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        STUDIO_BUILTIN_BADGES.forEach { badge ->
                                            PwaOutlineButton("${badge.emoji} ${badge.label}", onClick = {
                                                if (doc.layers.size < STUDIO_MAX_LAYERS) {
                                                    val layer = StudioLayer.StickerLayer(
                                                        id = "stk-${UUID.randomUUID().toString().take(8)}",
                                                        name = badge.label,
                                                        emoji = badge.emoji,
                                                    )
                                                    commit { it.copy(layers = it.layers + layer) }
                                                    selectedLayerId = layer.id
                                                    drawActive = false
                                                }
                                            })
                                        }
                                    }

                                    HorizontalDivider(color = Pwa.Border)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Minha coleção (${stickersState.stickers.size})", style = MaterialTheme.typography.titleSmall)
                                        PwaTextButton("Sincronizar", onClick = onRefreshStickers)
                                    }
                                    OutlinedTextField(
                                        value = stickerSearch,
                                        onValueChange = { stickerSearch = it },
                                        label = { Text("Buscar na coleção pessoal") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    val filteredStickers = stickersState.stickers.filter { s ->
                                        val q = stickerSearch.trim().lowercase()
                                        q.isBlank() || s.name.lowercase().contains(q) || s.category.lowercase().contains(q)
                                    }
                                    if (stickersState.loading) {
                                        Text("Carregando figurinhas sincronizadas…", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                                    } else if (filteredStickers.isEmpty()) {
                                        Text("Nenhuma figurinha pessoal salva ainda.", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                                    } else {
                                        filteredStickers.forEach { sticker ->
                                            val bytes = stickersState.bytesByFileKey[sticker.fileKey]
                                            if (bytes == null) onLoadStickerBytes(sticker.fileKey)
                                            val thumbBmp = remember(bytes) {
                                                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .border(1.dp, Pwa.Border, RoundedCornerShape(8.dp))
                                                    .background(Pwa.Card, RoundedCornerShape(8.dp))
                                                    .padding(8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                CheckerboardBox(
                                                    modifier = Modifier.size(60.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Pwa.Border, RoundedCornerShape(6.dp)),
                                                ) {
                                                    if (thumbBmp != null) {
                                                        Image(
                                                            bitmap = thumbBmp.asImageBitmap(),
                                                            contentDescription = sticker.name,
                                                            contentScale = ContentScale.Fit,
                                                            modifier = Modifier.fillMaxSize(),
                                                        )
                                                    } else {
                                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(sticker.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("${sticker.width}×${sticker.height} • ${sticker.category} • ${sticker.sourcePlatform.uppercase()}", style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                                                    PwaFlowRow(horizontalGap = 4.dp, verticalGap = 4.dp) {
                                                        PwaOutlineButton("Inserir", onClick = {
                                                            val assetKey = "sticker:${sticker.fileKey}"
                                                            if (!bitmapCache.containsKey(assetKey) && thumbBmp != null) {
                                                                bitmapCache[assetKey] = thumbBmp
                                                            }
                                                            val layer = StudioLayer.StickerLayer(
                                                                id = "stk-${UUID.randomUUID().toString().take(8)}",
                                                                name = sticker.name,
                                                                assetKey = assetKey,
                                                                stickerId = sticker.id,
                                                            )
                                                            commit { it.copy(layers = it.layers + layer) }
                                                            selectedLayerId = layer.id
                                                            drawActive = false
                                                            feedbackBanner = "Figurinha inserida na composição"
                                                        })
                                                        PwaPrimaryButton("Enviar", onClick = {
                                                            busyMessage = "Preparando figurinha…"
                                                            onPrepareStickerAttachment(sticker) { res ->
                                                                busyMessage = null
                                                                res.onSuccess { onDismiss() }
                                                                    .onFailure { errorBanner = it.message ?: "Falha ao anexar figurinha." }
                                                            }
                                                        })
                                                        PwaOutlineButton("Editar", onClick = {
                                                            if (thumbBmp != null) {
                                                                val key = "sticker-edit-${sticker.id}-${UUID.randomUUID()}"
                                                                bitmapCache[key] = thumbBmp
                                                                stickerName = sticker.name
                                                                stickerCategory = sticker.category
                                                                commit { prev ->
                                                                    prev.copy(
                                                                        mode = StudioMode.Sticker,
                                                                        baseAssetKey = key,
                                                                        originalAssetKey = key,
                                                                        baseWidth = thumbBmp.width,
                                                                        baseHeight = thumbBmp.height,
                                                                        transparentBackground = true,
                                                                        resizePreset = StudioResizePreset.Sticker,
                                                                        crop = StudioCropRect(),
                                                                        cutoutShape = StudioCutoutShape.None,
                                                                        bgRemoveEnabled = false,
                                                                        stickerBorderWidth = 0,
                                                                        stickerShadow = false,
                                                                    )
                                                                }
                                                            }
                                                        })
                                                        PwaTextButton("Renomear", onClick = {
                                                            renamingSticker = sticker
                                                            renameDraft = sticker.name
                                                        })
                                                        PwaTextButton("Excluir", onClick = { onDeleteSticker(sticker.id) })
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                NativeStudioTab.Layers -> {
                                    PwaFlowRow {
                                        PwaOutlineButton("+ Imagem", onClick = { overlayPicker.launch(arrayOf("image/*")) })
                                        PwaOutlineButton("+ Texto", onClick = { activeTab = NativeStudioTab.Text })
                                        PwaOutlineButton("+ Figurinha", onClick = { activeTab = NativeStudioTab.Stickers })
                                    }
                                    if (selectedLayer != null) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().border(1.dp, Pwa.Border, RoundedCornerShape(8.dp)).padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text("Camada ativa: ${selectedLayer.name}", style = MaterialTheme.typography.titleSmall)
                                            LabeledSlider("Escala (${(selectedLayer.scale * 100).roundToInt()}%)", selectedLayer.scale, 0.2f..2.5f) { s ->
                                                updateSelectedLayer { it.withTransform(scale = s) }
                                            }
                                            LabeledSlider("Rotação (${selectedLayer.rotation.roundToInt()}°)", selectedLayer.rotation, -180f..180f) { r ->
                                                updateSelectedLayer { it.withTransform(rotation = r) }
                                            }
                                            LabeledSlider("Opacidade (${(selectedLayer.opacity * 100).roundToInt()}%)", selectedLayer.opacity, 0.1f..1f) { o ->
                                                updateSelectedLayer { it.withTransform(opacity = o) }
                                            }
                                            PwaFlowRow {
                                                PwaOutlineButton("Subir", onClick = { commit { it.copy(layers = reorderStudioLayers(it.layers, selectedLayer.id, moveUp = true)) } })
                                                PwaOutlineButton("Descer", onClick = { commit { it.copy(layers = reorderStudioLayers(it.layers, selectedLayer.id, moveUp = false)) } })
                                                PwaOutlineButton("Duplicar", onClick = {
                                                    val (next, dupId) = duplicateStudioLayer(doc.layers, selectedLayer.id, "dup-${UUID.randomUUID().toString().take(8)}")
                                                    if (dupId != null) {
                                                        commit { it.copy(layers = next) }
                                                        selectedLayerId = dupId
                                                    }
                                                })
                                                PwaTextButton("Excluir", onClick = {
                                                    commit { it.copy(layers = it.layers.filterNot { l -> l.id == selectedLayer.id }) }
                                                    selectedLayerId = null
                                                })
                                            }
                                        }
                                    }
                                    if (doc.layers.isEmpty()) {
                                        Text("Nenhuma camada extra adicionada ainda.", style = MaterialTheme.typography.bodySmall, color = Pwa.MutedForeground)
                                    } else {
                                        doc.layers.reversed().forEach { layer ->
                                            val isSel = layer.id == selectedLayerId
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .border(1.dp, if (isSel) Pwa.Primary else Pwa.Border, RoundedCornerShape(6.dp))
                                                    .clickable { selectedLayerId = layer.id }
                                                    .padding(8.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(layer.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(if (layer.locked) "Bloqueada" else if (!layer.visible) "Oculta" else "Visível", style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                                                }
                                                Row {
                                                    PwaTextButton(if (layer.visible) "Ocultar" else "Mostrar", onClick = {
                                                        commit { prev -> prev.copy(layers = prev.layers.map { if (it.id == layer.id) it.withTransform(visible = !it.visible) else it }) }
                                                    })
                                                    PwaTextButton(if (layer.locked) "Destravar" else "Travar", onClick = {
                                                        commit { prev -> prev.copy(layers = prev.layers.map { if (it.id == layer.id) it.withTransform(locked = !it.locked) else it }) }
                                                    })
                                                }
                                            }
                                        }
                                    }
                                }

                                NativeStudioTab.Export -> {
                                    Text("Formato de exportação", style = MaterialTheme.typography.titleSmall)
                                    PwaFlowRow {
                                        StudioExportFormat.entries.forEach { fmt ->
                                            if (doc.exportFormat == fmt) PwaPrimaryButton(fmt.label, onClick = {})
                                            else PwaOutlineButton(fmt.label, onClick = { commit { it.copy(exportFormat = fmt) } })
                                        }
                                    }
                                    if (doc.exportFormat != StudioExportFormat.Png) {
                                        LabeledSlider("Qualidade (${doc.exportQuality}%)", doc.exportQuality.toFloat(), 60f..100f) { q ->
                                            commit { it.copy(exportQuality = q.roundToInt()) }
                                        }
                                    }
                                    if (input.editingAttachmentFileId != null) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = replaceExisting, onCheckedChange = { replaceExisting = it })
                                            Text(
                                                if (replaceExisting) "Substituir anexo no compositor (original preservado para restauração)"
                                                else "Manter original anexada e adicionar versão editada",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            runExport(label = "Exportando e enviando…") { bytes, _, fmt ->
                                                val baseName = if (doc.mode == StudioMode.Sticker) stickerName.trim().ifBlank { "figurinha" }
                                                else (input.filename?.substringBeforeLast('.') ?: "estudio-imagem") + "-editada"
                                                val cleanName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80) + "." + fmt.ext
                                                onAttachExported(
                                                    cleanName,
                                                    fmt.mimeType,
                                                    bytes,
                                                    if (replaceExisting) input.editingAttachmentFileId else null,
                                                    doc.mode == StudioMode.Sticker,
                                                )
                                                onDismiss()
                                            }
                                        },
                                        enabled = busyMessage == null,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Anexar ao compositor") }

                                    OutlinedButton(
                                        onClick = {
                                            runExport(label = "Salvando na galeria…") { bytes, _, fmt ->
                                                val name = (stickerName.trim().ifBlank { "notifique-me-estudio" })
                                                    .replace(Regex("[^a-zA-Z0-9._-]"), "_").take(60) + "-${System.currentTimeMillis()}.${fmt.ext}"
                                                scope.launch {
                                                    val result = withContext(Dispatchers.IO) {
                                                        NativeImageStudioEngine.saveExportToGallery(context, bytes, name, fmt.mimeType)
                                                    }
                                                    result.onSuccess { feedbackBanner = it }
                                                        .onFailure { errorBanner = it.message ?: "Falha ao salvar no aparelho." }
                                                }
                                            }
                                        },
                                        enabled = busyMessage == null,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Salvar na galeria do aparelho") }
                                }
                            }
                            Spacer(Modifier.height(32.dp))
                        }
                    }
                }
            }
        }
    }

    // Fullscreen Before/After Preview Dialog
    val meta = fullPreviewMeta
    if (fullPreviewOpen && meta != null) {
        val (renderedBmp, infoLine) = meta
        val originalBmp = doc.originalAssetKey?.let { bitmapCache[it] }
        Dialog(onDismissRequest = { fullPreviewOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pré-visualização final", style = MaterialTheme.typography.titleMedium)
                            Text(infoLine, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                        }
                        if (originalBmp != null) {
                            PwaOutlineButton(if (fullPreviewBefore) "Ver Editada" else "Antes/Depois", onClick = { fullPreviewBefore = !fullPreviewBefore })
                        }
                        PwaTextButton("Fechar", onClick = { fullPreviewOpen = false })
                    }
                    CheckerboardBox(modifier = Modifier.weight(1f).fillMaxWidth().border(1.dp, Pwa.Border)) {
                        val shown = if (fullPreviewBefore && originalBmp != null) originalBmp else renderedBmp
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

    // Rename Sticker Dialog
    val targetRename = renamingSticker
    if (targetRename != null) {
        AlertDialog(
            onDismissRequest = { renamingSticker = null },
            title = { Text("Renomear figurinha") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("Novo nome") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleaned = renameDraft.trim()
                    if (cleaned.isNotEmpty()) onRenameSticker(targetRename.id, cleaned)
                    renamingSticker = null
                }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { renamingSticker = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun ColorSwatchRow(selectedArgb: Int, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        STUDIO_COLOR_SWATCHES.forEach { argb ->
            val selected = argb == selectedArgb
            Box(
                modifier = Modifier
                    .size(if (selected) 28.dp else 24.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(if (selected) 2.5.dp else 1.dp, if (selected) Pwa.Primary else Color.Gray, CircleShape)
                    .clickable { onPick(argb) },
            )
        }
    }
}

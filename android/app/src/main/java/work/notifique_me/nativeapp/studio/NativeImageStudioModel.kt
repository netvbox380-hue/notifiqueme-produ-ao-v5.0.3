package work.notifique_me.nativeapp.studio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared contract mirror of `shared/imageStudio.ts` for 100% functional parity
 * between Android Native (Kotlin/Jetpack Compose) and PWA (React/Canvas 2D).
 */

internal enum class StudioMode(val label: String) {
    Photo("Foto"),
    Sticker("Figurinha"),
    Compose("Composição"),
}

internal enum class StudioFilterId(val id: String, val label: String, val matrix: FloatArray) {
    Original(
        "original",
        "Original",
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Vivid(
        "vivid",
        "Vívido",
        floatArrayOf(
            1.26f, -0.09f, -0.09f, 0f, 4f,
            -0.09f, 1.26f, -0.09f, 0f, 4f,
            -0.09f, -0.09f, 1.26f, 0f, 4f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    BlackAndWhite(
        "bw",
        "P&B",
        floatArrayOf(
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Sepia(
        "sepia",
        "Sépia",
        floatArrayOf(
            0.393f, 0.769f, 0.189f, 0f, 0f,
            0.349f, 0.686f, 0.168f, 0f, 0f,
            0.272f, 0.534f, 0.131f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Warm(
        "warm",
        "Quente",
        floatArrayOf(
            1.12f, 0f, 0f, 0f, 10f,
            0f, 1.03f, 0f, 0f, 4f,
            0f, 0f, 0.88f, 0f, -6f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Cool(
        "cool",
        "Frio",
        floatArrayOf(
            0.88f, 0f, 0f, 0f, -6f,
            0f, 1.02f, 0f, 0f, 2f,
            0f, 0f, 1.16f, 0f, 12f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Vintage(
        "vintage",
        "Vintage",
        floatArrayOf(
            0.92f, 0.18f, 0.06f, 0f, 14f,
            0.08f, 0.88f, 0.08f, 0f, 10f,
            0.04f, 0.12f, 0.72f, 0f, 16f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Dramatic(
        "dramatic",
        "Dramático",
        floatArrayOf(
            1.35f, -0.1f, -0.1f, 0f, -18f,
            -0.1f, 1.35f, -0.1f, 0f, -18f,
            -0.1f, -0.1f, 1.35f, 0f, -18f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
    Soft(
        "soft",
        "Suave",
        floatArrayOf(
            0.92f, 0.04f, 0.04f, 0f, 18f,
            0.04f, 0.92f, 0.04f, 0f, 18f,
            0.04f, 0.04f, 0.92f, 0f, 20f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
}

internal enum class StudioAspectRatio(val id: String, val label: String, val ratio: Float?) {
    Free("free", "Livre", null),
    Square("1:1", "1:1", 1f),
    FourThree("4:3", "4:3", 4f / 3f),
    SixteenNine("16:9", "16:9", 16f / 9f),
    NineSixteen("9:16", "9:16", 9f / 16f),
    FourFive("4:5", "4:5", 4f / 5f),
}

internal enum class StudioCutoutShape(val id: String, val label: String) {
    None("none", "Livre"),
    Circle("circle", "Círculo"),
    Rounded("rounded", "Arredondado"),
    Heart("heart", "Coração"),
    Star("star", "Estrela"),
    Badge("badge", "Selo"),
}

internal enum class StudioResizePreset(val id: String, val label: String, val maxSide: Int?) {
    Original("original", "Original", null),
    FullHd("1920", "Full HD", 1920),
    Hd("1080", "HD 1080px", 1080),
    Compact("720", "720px", 720),
    Sticker("512", "512×512", 512),
    Custom("custom", "Personalizado", null),
}

internal enum class StudioExportFormat(val mimeType: String, val ext: String, val label: String) {
    Png("image/png", "png", "PNG (Alpha)"),
    Webp("image/webp", "webp", "WebP"),
    Jpeg("image/jpeg", "jpg", "JPEG"),
}

internal enum class StudioDrawTool(val label: String) {
    Pen("Caneta"),
    Highlighter("Marca"),
    Eraser("Borracha"),
}

internal enum class StudioFontFamily(val label: String) {
    Sans("SANS"),
    Serif("SERIF"),
    Mono("MONO"),
}

internal data class StudioAdjustments(
    val brightness: Int = 0, // -100..100
    val contrast: Int = 0,   // -100..100
    val saturation: Int = 0, // -100..100
    val warmth: Int = 0,     // -100..100
    val sharpness: Int = 0,  // 0..100
    val blur: Int = 0,       // 0..100
    val opacity: Int = 100,  // 10..100
)

internal data class StudioCropRect(
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 1f,
    val height: Float = 1f,
)

internal data class StudioPoint(val x: Float, val y: Float)

internal data class StudioStroke(
    val id: String,
    val tool: StudioDrawTool,
    val colorArgb: Int,
    val size: Float,
    val opacity: Float,
    val points: List<StudioPoint>,
)

internal sealed interface StudioLayer {
    val id: String
    val name: String
    val x: Float
    val y: Float
    val scale: Float
    val rotation: Float
    val opacity: Float
    val visible: Boolean
    val locked: Boolean

    fun withTransform(
        x: Float = this.x,
        y: Float = this.y,
        scale: Float = this.scale,
        rotation: Float = this.rotation,
        opacity: Float = this.opacity,
        visible: Boolean = this.visible,
        locked: Boolean = this.locked,
    ): StudioLayer

    data class ImageLayer(
        override val id: String,
        override val name: String,
        val assetKey: String,
        override val x: Float = 0.5f,
        override val y: Float = 0.5f,
        override val scale: Float = 1f,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        override val locked: Boolean = false,
        val flipH: Boolean = false,
        val flipV: Boolean = false,
    ) : StudioLayer {
        override fun withTransform(
            x: Float, y: Float, scale: Float, rotation: Float, opacity: Float, visible: Boolean, locked: Boolean
        ) = copy(x = x, y = y, scale = scale, rotation = rotation, opacity = opacity, visible = visible, locked = locked)
    }

    data class StickerLayer(
        override val id: String,
        override val name: String,
        val assetKey: String? = null,
        val emoji: String? = null,
        val stickerId: Long? = null,
        override val x: Float = 0.5f,
        override val y: Float = 0.5f,
        override val scale: Float = 0.9f,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        override val locked: Boolean = false,
    ) : StudioLayer {
        override fun withTransform(
            x: Float, y: Float, scale: Float, rotation: Float, opacity: Float, visible: Boolean, locked: Boolean
        ) = copy(x = x, y = y, scale = scale, rotation = rotation, opacity = opacity, visible = visible, locked = locked)
    }

    data class TextLayer(
        override val id: String,
        override val name: String,
        val text: String,
        val fontFamily: StudioFontFamily = StudioFontFamily.Sans,
        val bold: Boolean = true,
        val fontSize: Float = 38f,
        val colorArgb: Int = 0xFFFFFFFF.toInt(),
        val bgColorArgb: Int? = 0xFFEF4444.toInt(),
        val strokeColorArgb: Int? = 0xFF000000.toInt(),
        override val x: Float = 0.5f,
        override val y: Float = 0.5f,
        override val scale: Float = 1f,
        override val rotation: Float = 0f,
        override val opacity: Float = 1f,
        override val visible: Boolean = true,
        override val locked: Boolean = false,
    ) : StudioLayer {
        override fun withTransform(
            x: Float, y: Float, scale: Float, rotation: Float, opacity: Float, visible: Boolean, locked: Boolean
        ) = copy(x = x, y = y, scale = scale, rotation = rotation, opacity = opacity, visible = visible, locked = locked)
    }
}

internal data class StudioDocumentState(
    val mode: StudioMode = StudioMode.Photo,
    val baseAssetKey: String? = null,
    val baseWidth: Int = 1080,
    val baseHeight: Int = 1080,
    val originalAssetKey: String? = null,
    val transparentBackground: Boolean = true,
    val canvasBgColorArgb: Int = 0xFF111827.toInt(),
    val aspectRatio: StudioAspectRatio = StudioAspectRatio.Free,
    val crop: StudioCropRect = StudioCropRect(),
    val rotation90: Int = 0, // 0, 90, 180, 270
    val fineRotation: Float = 0f, // -180..180
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val resizePreset: StudioResizePreset = StudioResizePreset.Original,
    val customWidth: Int = 1080,
    val customHeight: Int = 1080,
    val filter: StudioFilterId = StudioFilterId.Original,
    val adjustments: StudioAdjustments = StudioAdjustments(),
    val cutoutShape: StudioCutoutShape = StudioCutoutShape.None,
    val bgRemoveEnabled: Boolean = false,
    val bgRemoveColorArgb: Int = 0xFFFFFFFF.toInt(),
    val bgRemoveTolerance: Int = 28,
    val stickerBorderWidth: Int = 0,
    val stickerBorderColorArgb: Int = 0xFFFFFFFF.toInt(),
    val stickerShadow: Boolean = false,
    val layers: List<StudioLayer> = emptyList(),
    val strokes: List<StudioStroke> = emptyList(),
    val exportFormat: StudioExportFormat = StudioExportFormat.Png,
    val exportQuality: Int = 92,
)

internal data class StudioHistoryState(
    val past: List<StudioDocumentState> = emptyList(),
    val present: StudioDocumentState,
    val future: List<StudioDocumentState> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun push(next: StudioDocumentState): StudioHistoryState = StudioHistoryState(
        past = (past + present).takeLast(STUDIO_MAX_HISTORY_STEPS),
        present = next,
        future = emptyList(),
    )

    fun undo(): StudioHistoryState {
        if (past.isEmpty()) return this
        val previous = past.last()
        return StudioHistoryState(
            past = past.dropLast(1),
            present = previous,
            future = (listOf(present) + future).take(STUDIO_MAX_HISTORY_STEPS),
        )
    }

    fun redo(): StudioHistoryState {
        if (future.isEmpty()) return this
        val next = future.first()
        return StudioHistoryState(
            past = (past + present).takeLast(STUDIO_MAX_HISTORY_STEPS),
            present = next,
            future = future.drop(1),
        )
    }
}

internal data class StudioBuiltinBadge(val id: String, val emoji: String, val label: String)

internal val STUDIO_BUILTIN_BADGES = listOf(
    StudioBuiltinBadge("promo", "🔥", "Promo"),
    StudioBuiltinBadge("ok", "✅", "Confirmado"),
    StudioBuiltinBadge("star", "⭐", "Destaque"),
    StudioBuiltinBadge("gift", "🎁", "Brinde"),
    StudioBuiltinBadge("alert", "⚡", "Urgente"),
    StudioBuiltinBadge("heart", "❤️", "Favorito"),
    StudioBuiltinBadge("bell", "🔔", "Aviso"),
    StudioBuiltinBadge("crown", "👑", "VIP"),
)

internal val STUDIO_COLOR_SWATCHES: List<Int> = listOf(
    0xFFFFFFFF.toInt(),
    0xFF000000.toInt(),
    0xFFEF4444.toInt(),
    0xFFF97316.toInt(),
    0xFFFACC15.toInt(),
    0xFF22C55E.toInt(),
    0xFF06B6D4.toInt(),
    0xFF3B82F6.toInt(),
    0xFFA855F7.toInt(),
    0xFFEC4899.toInt(),
)

internal const val STUDIO_MAX_HISTORY_STEPS = 30
internal const val STUDIO_MAX_LAYERS = 24
internal const val STUDIO_MAX_STROKES = 200
internal const val STUDIO_MAX_DIMENSION = 2048
internal const val STUDIO_MIN_DIMENSION = 64

internal fun initialStudioDocument(mode: StudioMode = StudioMode.Photo): StudioDocumentState {
    val isSticker = mode == StudioMode.Sticker
    return StudioDocumentState(
        mode = mode,
        baseWidth = if (isSticker) 512 else 1080,
        baseHeight = if (isSticker) 512 else 1080,
        transparentBackground = isSticker || mode == StudioMode.Compose,
        aspectRatio = if (isSticker) StudioAspectRatio.Square else StudioAspectRatio.Free,
        resizePreset = if (isSticker) StudioResizePreset.Sticker else StudioResizePreset.Original,
        customWidth = if (isSticker) 512 else 1080,
        customHeight = if (isSticker) 512 else 1080,
        stickerBorderWidth = if (isSticker) 8 else 0,
        stickerShadow = isSticker,
        exportFormat = StudioExportFormat.Png,
    )
}

internal fun computeCropBoundsForAspect(
    imageWidth: Int,
    imageHeight: Int,
    aspect: StudioAspectRatio,
): StudioCropRect {
    val target = aspect.ratio ?: return StudioCropRect()
    if (imageWidth <= 0 || imageHeight <= 0) return StudioCropRect()
    val current = imageWidth.toFloat() / imageHeight.toFloat()
    if (abs(current - target) < 0.001f) return StudioCropRect()
    return if (current > target) {
        val newW = target / current
        StudioCropRect(x = (1f - newW) / 2f, y = 0f, width = newW, height = 1f)
    } else {
        val newH = current / target
        StudioCropRect(x = 0f, y = (1f - newH) / 2f, width = 1f, height = newH)
    }
}

internal fun computeOutputDimensions(
    croppedWidth: Int,
    croppedHeight: Int,
    preset: StudioResizePreset,
    customWidth: Int = croppedWidth,
    customHeight: Int = croppedHeight,
): Pair<Int, Int> {
    val safeW = max(STUDIO_MIN_DIMENSION, croppedWidth)
    val safeH = max(STUDIO_MIN_DIMENSION, croppedHeight)
    if (preset == StudioResizePreset.Sticker) return 512 to 512
    if (preset == StudioResizePreset.Custom) {
        return customWidth.coerceIn(STUDIO_MIN_DIMENSION, STUDIO_MAX_DIMENSION) to
            customHeight.coerceIn(STUDIO_MIN_DIMENSION, STUDIO_MAX_DIMENSION)
    }
    val maxSide = preset.maxSide ?: STUDIO_MAX_DIMENSION
    val longest = max(safeW, safeH)
    if (longest <= maxSide) return safeW to safeH
    val scale = maxSide.toFloat() / longest.toFloat()
    return max(STUDIO_MIN_DIMENSION, (safeW * scale).roundToInt()) to
        max(STUDIO_MIN_DIMENSION, (safeH * scale).roundToInt())
}

internal fun computeStudioCanvasSize(doc: StudioDocumentState): Pair<Int, Int> {
    val swapped = doc.rotation90 == 90 || doc.rotation90 == 270
    val rawW = if (swapped) doc.baseHeight else doc.baseWidth
    val rawH = if (swapped) doc.baseWidth else doc.baseHeight
    val croppedW = max(STUDIO_MIN_DIMENSION, (rawW * doc.crop.width).roundToInt())
    val croppedH = max(STUDIO_MIN_DIMENSION, (rawH * doc.crop.height).roundToInt())
    return computeOutputDimensions(
        croppedWidth = croppedW,
        croppedHeight = croppedH,
        preset = if (doc.mode == StudioMode.Sticker) StudioResizePreset.Sticker else doc.resizePreset,
        customWidth = doc.customWidth,
        customHeight = doc.customHeight,
    )
}

internal fun reorderStudioLayers(
    layers: List<StudioLayer>,
    layerId: String,
    moveUp: Boolean,
): List<StudioLayer> {
    val idx = layers.indexOfFirst { it.id == layerId }
    if (idx < 0) return layers
    val mutable = layers.toMutableList()
    val item = mutable.removeAt(idx)
    val nextIdx = if (moveUp) min(mutable.size, idx + 1) else max(0, idx - 1)
    mutable.add(nextIdx, item)
    return mutable
}

internal fun duplicateStudioLayer(
    layers: List<StudioLayer>,
    layerId: String,
    newId: String,
): Pair<List<StudioLayer>, String?> {
    if (layers.size >= STUDIO_MAX_LAYERS) return layers to null
    val source = layers.firstOrNull { it.id == layerId } ?: return layers to null
    val nx = min(0.92f, source.x + 0.05f)
    val ny = min(0.92f, source.y + 0.05f)
    val copy: StudioLayer = when (source) {
        is StudioLayer.ImageLayer -> source.copy(id = newId, name = "${source.name} (cópia)", x = nx, y = ny, locked = false)
        is StudioLayer.StickerLayer -> source.copy(id = newId, name = "${source.name} (cópia)", x = nx, y = ny, locked = false)
        is StudioLayer.TextLayer -> source.copy(id = newId, name = "${source.name} (cópia)", x = nx, y = ny, locked = false)
    }
    return (layers + copy) to newId
}

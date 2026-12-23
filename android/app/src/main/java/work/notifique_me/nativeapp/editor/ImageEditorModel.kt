package work.notifique_me.nativeapp.editor

import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val EDITOR_MAX_HISTORY = 30
internal const val EDITOR_MIN_SCALE = 1f
internal const val EDITOR_MAX_SCALE = 5f

/** Aspect ratios for interactive crop (inspired by PessoasAqui ImageEditorDialog). */
internal enum class EditorCropRatio(val label: String, val ratio: Float?) {
    Free("Livre", null),
    Square("1:1", 1f),
    Portrait("4:5", 4f / 5f),
    FourThree("4:3", 4f / 3f),
    Landscape("16:9", 16f / 9f),
    Story("9:16", 9f / 16f),
}

internal enum class EditorCropHandle {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
    CENTER,
}

internal enum class EditorTool(val label: String) {
    Select("Selecionar"),
    Crop("Recortar"),
    Transform("Girar"),
    Text("Texto"),
    Shapes("Formas"),
    Draw("Desenhar"),
    Stickers("Figurinhas"),
}

internal enum class EditorShapeKind(val label: String) {
    Circle("Círculo"),
    Rectangle("Retângulo"),
    Arrow("Seta"),
}

internal enum class ArrowDragPart { NONE, TIP, BASE, BODY }

/** Ready-to-use model hook for sticker creation (supports auto background removal + geometric cutouts). */
internal enum class StickerCutoutShape(val label: String) {
    AutoBackground("Auto-fundo"),
    RoundedSquare("Arredondado"),
    Circle("Circular"),
    Square("Quadrado"),
    None("Sem recorte"),
}

internal data class StickerCutoutSpec(
    val shape: StickerCutoutShape = StickerCutoutShape.AutoBackground,
    val whiteBorder: Boolean = true,
    val outputSizePx: Int = 512,
    val autoTolerance: Int = 36,
)

internal data class NormalizedPoint(val x: Float, val y: Float)

internal data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun clamped(): NormalizedRect {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return NormalizedRect(l, t, r, b)
    }

    companion object {
        val FULL = NormalizedRect(0f, 0f, 1f, 1f)
    }
}

internal data class EditorTextItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val fontSizeSp: Float = 28f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val outlineColorArgb: Int? = 0xFF000000.toInt(),
    val backgroundColorArgb: Int? = null,
    val bold: Boolean = true,
)

internal data class EditorShape(
    val id: String = UUID.randomUUID().toString(),
    val kind: EditorShapeKind,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val colorArgb: Int,
    val isFilled: Boolean,
    val strokeWidthDp: Float = 5f,
) {
    val minX: Float get() = min(startX, endX)
    val maxX: Float get() = max(startX, endX)
    val minY: Float get() = min(startY, endY)
    val maxY: Float get() = max(startY, endY)
    val centerX: Float get() = (startX + endX) / 2f
    val centerY: Float get() = (startY + endY) / 2f

    fun moveBy(dx: Float, dy: Float): EditorShape = copy(
        startX = startX + dx,
        startY = startY + dy,
        endX = endX + dx,
        endY = endY + dy,
    )

    fun arrowAngleDegrees(imageAspect: Float = 1f): Float {
        val safeAspect = if (imageAspect > 0f) imageAspect else 1f
        val rad = atan2((endY - startY).toDouble(), ((endX - startX) * safeAspect).toDouble())
        var deg = Math.toDegrees(rad).toFloat()
        if (deg < 0f) deg += 360f
        return deg
    }

    fun rotatedArrow(deltaDegrees: Float, imageAspect: Float = 1f): EditorShape {
        if (kind != EditorShapeKind.Arrow) return this
        val safeAspect = if (imageAspect > 0f) imageAspect else 1f
        val midX = centerX
        val midY = centerY
        val rad = Math.toRadians(deltaDegrees.toDouble())
        val cosA = cos(rad)
        val sinA = sin(rad)
        fun rotatePt(px: Float, py: Float): Pair<Float, Float> {
            val dx = (px - midX) * safeAspect
            val dy = py - midY
            val rx = (dx * cosA - dy * sinA) / safeAspect
            val ry = dx * sinA + dy * cosA
            return (midX + rx).toFloat() to (midY + ry).toFloat()
        }
        val (nsx, nsy) = rotatePt(startX, startY)
        val (nex, ney) = rotatePt(endX, endY)
        return copy(startX = nsx, startY = nsy, endX = nex, endY = ney)
    }

    fun circleRadiusNorm(imageAspect: Float = 1f): Float {
        val safeAspect = if (imageAspect > 0f) imageAspect else 1f
        return max(0.03f, hypot(((endX - startX) * safeAspect).toDouble(), (endY - startY).toDouble()).toFloat())
    }
}

internal data class EditorStroke(
    val id: String = UUID.randomUUID().toString(),
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val strokeWidthDp: Float = 6f,
    val isHighlighter: Boolean = false,
    val isBlur: Boolean = false,
)

internal data class EditorStickerOverlay(
    val id: String = UUID.randomUUID().toString(),
    val emoji: String? = null,
    val stickerFileKey: String? = null,
    val stickerLabel: String? = null,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val sizeFraction: Float = 0.22f,
)

internal data class EditorState(
    val bitmapId: Int = 0,
    val texts: List<EditorTextItem> = emptyList(),
    val shapes: List<EditorShape> = emptyList(),
    val strokes: List<EditorStroke> = emptyList(),
    val stickers: List<EditorStickerOverlay> = emptyList(),
    val hasGeometricChanges: Boolean = false,
) {
    val isModified: Boolean
        get() = bitmapId != 0 ||
            hasGeometricChanges ||
            texts.isNotEmpty() ||
            shapes.isNotEmpty() ||
            strokes.isNotEmpty() ||
            stickers.isNotEmpty()
}

internal data class EditorHistory(
    val past: List<EditorState> = emptyList(),
    val present: EditorState = EditorState(),
    val future: List<EditorState> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun push(next: EditorState): EditorHistory {
        if (next == present) return this
        return EditorHistory(
            past = (past + present).takeLast(EDITOR_MAX_HISTORY),
            present = next,
            future = emptyList(),
        )
    }

    fun undo(): EditorHistory {
        if (past.isEmpty()) return this
        val previous = past.last()
        return EditorHistory(
            past = past.dropLast(1),
            present = previous,
            future = (listOf(present) + future).take(EDITOR_MAX_HISTORY),
        )
    }

    fun redo(): EditorHistory {
        if (future.isEmpty()) return this
        val next = future.first()
        return EditorHistory(
            past = (past + present).takeLast(EDITOR_MAX_HISTORY),
            present = next,
            future = future.drop(1),
        )
    }
}

internal val EDITOR_COLORS: List<Int> = listOf(
    0xFFFFFFFF.toInt(), // Branco
    0xFF121212.toInt(), // Preto
    0xFFFF1744.toInt(), // Vermelho alerta
    0xFF00E676.toInt(), // Verde esmeralda
    0xFF00E5FF.toInt(), // Ciano
    0xFFFFD600.toInt(), // Amarelo ouro
    0xFFFF9100.toInt(), // Laranja
    0xFF2979FF.toInt(), // Azul
    0xFFBB86FC.toInt(), // Roxo
    0xFFFF4081.toInt(), // Rosa
)

internal val EDITOR_QUICK_EMOJIS: List<String> = listOf(
    "😀", "😂", "😍", "🔥", "❤️", "👍",
    "👏", "🎉", "⭐", "✅", "⚠️", "🚨",
    "📢", "💰", "🎁", "📍", "⏰", "👇",
    "👉", "💯", "🙌", "🚀", "💥", "✨",
)

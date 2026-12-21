package work.notifique_me.nativeapp.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal object ImageEditorEngine {

    /** Fit-center image rect inside the canvas viewport without distortion. */
    fun computeBaseImageRect(
        canvasWidth: Float,
        canvasHeight: Float,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): RectF {
        if (canvasWidth <= 0f || canvasHeight <= 0f || bitmapWidth <= 0 || bitmapHeight <= 0) {
            return RectF(0f, 0f, 0f, 0f)
        }
        val imgAspect = bitmapWidth.toFloat() / bitmapHeight.toFloat()
        val canvasAspect = canvasWidth / canvasHeight
        val (dw, dh) = if (imgAspect > canvasAspect) {
            canvasWidth to (canvasWidth / imgAspect)
        } else {
            (canvasHeight * imgAspect) to canvasHeight
        }
        val left = (canvasWidth - dw) / 2f
        val top = (canvasHeight - dh) / 2f
        return RectF(left, top, left + dw, top + dh)
    }

    fun clampViewportOffset(
        offset: Offset,
        scale: Float,
        canvasWidth: Float,
        canvasHeight: Float,
    ): Offset {
        if (scale <= 1.001f || canvasWidth <= 0f || canvasHeight <= 0f) return Offset.Zero
        val maxX = ((canvasWidth * (scale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((canvasHeight * (scale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(
            x = offset.x.coerceIn(-maxX, maxX),
            y = offset.y.coerceIn(-maxY, maxY),
        )
    }

    fun imageNormToScreen(
        norm: NormalizedPoint,
        baseRect: RectF,
        viewportScale: Float,
        viewportOffset: Offset,
        canvasWidth: Float,
        canvasHeight: Float,
    ): Offset {
        val baseX = baseRect.left + norm.x * baseRect.width()
        val baseY = baseRect.top + norm.y * baseRect.height()
        val cx = canvasWidth / 2f
        val cy = canvasHeight / 2f
        return Offset(
            x = cx + (baseX - cx) * viewportScale + viewportOffset.x,
            y = cy + (baseY - cy) * viewportScale + viewportOffset.y,
        )
    }

    fun screenToImageNorm(
        screenPos: Offset,
        baseRect: RectF,
        viewportScale: Float,
        viewportOffset: Offset,
        canvasWidth: Float,
        canvasHeight: Float,
        clamp: Boolean = true,
    ): NormalizedPoint {
        val w = baseRect.width()
        val h = baseRect.height()
        if (w <= 0f || h <= 0f || viewportScale <= 0f) return NormalizedPoint(0.5f, 0.5f)
        val cx = canvasWidth / 2f
        val cy = canvasHeight / 2f
        val baseX = cx + (screenPos.x - viewportOffset.x - cx) / viewportScale
        val baseY = cy + (screenPos.y - viewportOffset.y - cy) / viewportScale
        val nx = (baseX - baseRect.left) / w
        val ny = (baseY - baseRect.top) / h
        return if (clamp) NormalizedPoint(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
        else NormalizedPoint(nx, ny)
    }

    fun cropNormToScreenRect(
        crop: NormalizedRect,
        baseRect: RectF,
        viewportScale: Float,
        viewportOffset: Offset,
        canvasWidth: Float,
        canvasHeight: Float,
    ): RectF {
        val tl = imageNormToScreen(
            NormalizedPoint(crop.left, crop.top),
            baseRect,
            viewportScale,
            viewportOffset,
            canvasWidth,
            canvasHeight,
        )
        val br = imageNormToScreen(
            NormalizedPoint(crop.right, crop.bottom),
            baseRect,
            viewportScale,
            viewportOffset,
            canvasWidth,
            canvasHeight,
        )
        return RectF(tl.x, tl.y, br.x, br.y)
    }

    /** Centered initial crop box respecting the target aspect ratio. */
    fun initialCropRect(
        imageWidth: Int,
        imageHeight: Int,
        ratio: EditorCropRatio,
    ): NormalizedRect {
        val targetRatio = ratio.ratio ?: return NormalizedRect(0.04f, 0.04f, 0.96f, 0.96f)
        if (imageWidth <= 0 || imageHeight <= 0) return NormalizedRect.FULL
        val imgAspect = imageWidth.toFloat() / imageHeight.toFloat()
        // Normalized width nw, normalized height nh satisfy (nw * imgAspect) / nh = targetRatio
        val maxSide = 0.92f
        val (nw, nh) = if (imgAspect > targetRatio) {
            val h = maxSide
            val w = ((h * targetRatio) / imgAspect).coerceAtMost(maxSide)
            w to ((w * imgAspect) / targetRatio).coerceAtMost(maxSide)
        } else {
            val w = maxSide
            val h = ((w * imgAspect) / targetRatio).coerceAtMost(maxSide)
            ((h * targetRatio) / imgAspect).coerceAtMost(maxSide) to h
        }
        val left = (1f - nw) / 2f
        val top = (1f - nh) / 2f
        return NormalizedRect(left, top, left + nw, top + nh).clamped()
    }

    /** Prioritizes 4 corners, then 4 edges, then interior CENTER. */
    fun hitTestCropHandle(
        touchScreen: Offset,
        screenCropRect: RectF,
        touchRadiusPx: Float,
    ): EditorCropHandle {
        val l = screenCropRect.left
        val t = screenCropRect.top
        val r = screenCropRect.right
        val b = screenCropRect.bottom
        val pad = touchRadiusPx * 0.25f

        return when {
            hypot((touchScreen.x - l).toDouble(), (touchScreen.y - t).toDouble()) <= touchRadiusPx -> EditorCropHandle.TOP_LEFT
            hypot((touchScreen.x - r).toDouble(), (touchScreen.y - t).toDouble()) <= touchRadiusPx -> EditorCropHandle.TOP_RIGHT
            hypot((touchScreen.x - l).toDouble(), (touchScreen.y - b).toDouble()) <= touchRadiusPx -> EditorCropHandle.BOTTOM_LEFT
            hypot((touchScreen.x - r).toDouble(), (touchScreen.y - b).toDouble()) <= touchRadiusPx -> EditorCropHandle.BOTTOM_RIGHT
            abs(touchScreen.x - l) <= touchRadiusPx && touchScreen.y in (t - pad)..(b + pad) -> EditorCropHandle.LEFT
            abs(touchScreen.x - r) <= touchRadiusPx && touchScreen.y in (t - pad)..(b + pad) -> EditorCropHandle.RIGHT
            abs(touchScreen.y - t) <= touchRadiusPx && touchScreen.x in (l - pad)..(r + pad) -> EditorCropHandle.TOP
            abs(touchScreen.y - b) <= touchRadiusPx && touchScreen.x in (l - pad)..(r + pad) -> EditorCropHandle.BOTTOM
            screenCropRect.contains(touchScreen.x, touchScreen.y) -> EditorCropHandle.CENTER
            else -> EditorCropHandle.NONE
        }
    }

    /**
     * Adjusts crop bounds while strictly preserving [0, 1], [minFrac], and (if set) exact [ratio]
     * accounting for [imageAspect]. Works smoothly across all 8 handles and interior move.
     */
    fun dragCropRect(
        initial: NormalizedRect,
        handle: EditorCropHandle,
        deltaNormX: Float,
        deltaNormY: Float,
        imageAspect: Float,
        ratio: EditorCropRatio,
        minFrac: Float = 0.08f,
    ): NormalizedRect {
        if (handle == EditorCropHandle.NONE) return initial
        val safeAspect = if (imageAspect > 0.01f) imageAspect else 1f
        val safeMin = minFrac.coerceIn(0.04f, 0.5f)

        if (handle == EditorCropHandle.CENTER) {
            val w = initial.width.coerceAtLeast(safeMin)
            val h = initial.height.coerceAtLeast(safeMin)
            val l = (initial.left + deltaNormX).coerceIn(0f, (1f - w).coerceAtLeast(0f))
            val t = (initial.top + deltaNormY).coerceIn(0f, (1f - h).coerceAtLeast(0f))
            return NormalizedRect(l, t, l + w, t + h).clamped()
        }

        val fixedRatio = ratio.ratio
        if (fixedRatio == null) {
            var l = initial.left
            var t = initial.top
            var r = initial.right
            var b = initial.bottom
            when (handle) {
                EditorCropHandle.TOP_LEFT -> {
                    l = (initial.left + deltaNormX).coerceIn(0f, initial.right - safeMin)
                    t = (initial.top + deltaNormY).coerceIn(0f, initial.bottom - safeMin)
                }
                EditorCropHandle.TOP_RIGHT -> {
                    r = (initial.right + deltaNormX).coerceIn(initial.left + safeMin, 1f)
                    t = (initial.top + deltaNormY).coerceIn(0f, initial.bottom - safeMin)
                }
                EditorCropHandle.BOTTOM_LEFT -> {
                    l = (initial.left + deltaNormX).coerceIn(0f, initial.right - safeMin)
                    b = (initial.bottom + deltaNormY).coerceIn(initial.top + safeMin, 1f)
                }
                EditorCropHandle.BOTTOM_RIGHT -> {
                    r = (initial.right + deltaNormX).coerceIn(initial.left + safeMin, 1f)
                    b = (initial.bottom + deltaNormY).coerceIn(initial.top + safeMin, 1f)
                }
                EditorCropHandle.LEFT -> l = (initial.left + deltaNormX).coerceIn(0f, initial.right - safeMin)
                EditorCropHandle.RIGHT -> r = (initial.right + deltaNormX).coerceIn(initial.left + safeMin, 1f)
                EditorCropHandle.TOP -> t = (initial.top + deltaNormY).coerceIn(0f, initial.bottom - safeMin)
                EditorCropHandle.BOTTOM -> b = (initial.bottom + deltaNormY).coerceIn(initial.top + safeMin, 1f)
                else -> Unit
            }
            return NormalizedRect(l, t, r, b).clamped()
        }

        // Aspect-ratio locked: k = nw / nh = fixedRatio / imageAspect
        val k = fixedRatio / safeAspect
        val minW = max(safeMin, safeMin * k)
        val minH = minW / k

        fun clampedFromCorner(
            anchorX: Float,
            anchorY: Float,
            desiredW: Float,
            maxW: Float,
            maxH: Float,
            growRight: Boolean,
            growDown: Boolean,
        ): NormalizedRect {
            val cappedMaxW = min(maxW, maxH * k)
            val safeMinW = min(minW, cappedMaxW)
            val w = desiredW.coerceIn(safeMinW, cappedMaxW)
            val h = w / k
            val l = if (growRight) anchorX else anchorX - w
            val r = if (growRight) anchorX + w else anchorX
            val t = if (growDown) anchorY else anchorY - h
            val b = if (growDown) anchorY + h else anchorY
            return NormalizedRect(l, t, r, b).clamped()
        }

        return when (handle) {
            EditorCropHandle.BOTTOM_RIGHT -> clampedFromCorner(
                anchorX = initial.left,
                anchorY = initial.top,
                desiredW = max(initial.width + deltaNormX, (initial.height + deltaNormY) * k),
                maxW = 1f - initial.left,
                maxH = 1f - initial.top,
                growRight = true,
                growDown = true,
            )
            EditorCropHandle.TOP_LEFT -> clampedFromCorner(
                anchorX = initial.right,
                anchorY = initial.bottom,
                desiredW = max(initial.width - deltaNormX, (initial.height - deltaNormY) * k),
                maxW = initial.right,
                maxH = initial.bottom,
                growRight = false,
                growDown = false,
            )
            EditorCropHandle.TOP_RIGHT -> clampedFromCorner(
                anchorX = initial.left,
                anchorY = initial.bottom,
                desiredW = max(initial.width + deltaNormX, (initial.height - deltaNormY) * k),
                maxW = 1f - initial.left,
                maxH = initial.bottom,
                growRight = true,
                growDown = false,
            )
            EditorCropHandle.BOTTOM_LEFT -> clampedFromCorner(
                anchorX = initial.right,
                anchorY = initial.top,
                desiredW = max(initial.width - deltaNormX, (initial.height + deltaNormY) * k),
                maxW = initial.right,
                maxH = 1f - initial.top,
                growRight = false,
                growDown = true,
            )
            EditorCropHandle.RIGHT -> {
                val maxH = min(initial.centerY, 1f - initial.centerY) * 2f
                val maxW = min(1f - initial.left, maxH * k)
                val w = (initial.width + deltaNormX).coerceIn(min(minW, maxW), maxW)
                val h = w / k
                NormalizedRect(initial.left, initial.centerY - h / 2f, initial.left + w, initial.centerY + h / 2f).clamped()
            }
            EditorCropHandle.LEFT -> {
                val maxH = min(initial.centerY, 1f - initial.centerY) * 2f
                val maxW = min(initial.right, maxH * k)
                val w = (initial.width - deltaNormX).coerceIn(min(minW, maxW), maxW)
                val h = w / k
                NormalizedRect(initial.right - w, initial.centerY - h / 2f, initial.right, initial.centerY + h / 2f).clamped()
            }
            EditorCropHandle.BOTTOM -> {
                val maxW = min(initial.centerX, 1f - initial.centerX) * 2f
                val maxH = min(1f - initial.top, maxW / k)
                val h = (initial.height + deltaNormY).coerceIn(min(minH, maxH), maxH)
                val w = h * k
                NormalizedRect(initial.centerX - w / 2f, initial.top, initial.centerX + w / 2f, initial.top + h).clamped()
            }
            EditorCropHandle.TOP -> {
                val maxW = min(initial.centerX, 1f - initial.centerX) * 2f
                val maxH = min(initial.bottom, maxW / k)
                val h = (initial.height - deltaNormY).coerceIn(min(minH, maxH), maxH)
                val w = h * k
                NormalizedRect(initial.centerX - w / 2f, initial.bottom - h, initial.centerX + w / 2f, initial.bottom).clamped()
            }
            else -> initial
        }
    }

    fun hitTestText(normTouch: NormalizedPoint, texts: List<EditorTextItem>): EditorTextItem? {
        for (item in texts.asReversed()) {
            val halfW = (0.16f + item.text.length.coerceAtMost(24) * 0.011f) * item.scale
            val lines = item.text.count { it == '\n' } + 1
            val halfH = (0.06f + (lines - 1) * 0.045f) * item.scale
            if (abs(normTouch.x - item.x) <= halfW && abs(normTouch.y - item.y) <= halfH) {
                return item
            }
        }
        return null
    }

    fun hitTestShape(
        normTouch: NormalizedPoint,
        shapes: List<EditorShape>,
        imageAspect: Float = 1f,
    ): Pair<EditorShape, ArrowDragPart>? {
        val safeAspect = if (imageAspect > 0.01f) imageAspect else 1f
        val handleTol = 0.075f
        for (shape in shapes.asReversed()) {
            when (shape.kind) {
                EditorShapeKind.Arrow -> {
                    val dTip = hypot(((normTouch.x - shape.endX) * safeAspect).toDouble(), (normTouch.y - shape.endY).toDouble()).toFloat()
                    if (dTip <= handleTol) return shape to ArrowDragPart.TIP
                    val dBase = hypot(((normTouch.x - shape.startX) * safeAspect).toDouble(), (normTouch.y - shape.startY).toDouble()).toFloat()
                    if (dBase <= handleTol) return shape to ArrowDragPart.BASE
                    val dSeg = distanceToSegment(
                        px = normTouch.x * safeAspect,
                        py = normTouch.y,
                        ax = shape.startX * safeAspect,
                        ay = shape.startY,
                        bx = shape.endX * safeAspect,
                        by = shape.endY,
                    )
                    if (dSeg <= 0.06f) return shape to ArrowDragPart.BODY
                }
                EditorShapeKind.Circle -> {
                    val radius = shape.circleRadiusNorm(safeAspect)
                    val dist = hypot(((normTouch.x - shape.startX) * safeAspect).toDouble(), (normTouch.y - shape.startY).toDouble()).toFloat()
                    val hit = if (shape.isFilled) dist <= radius + 0.04f
                    else abs(dist - radius) <= 0.065f || dist <= radius + 0.02f
                    if (hit) return shape to ArrowDragPart.BODY
                }
                EditorShapeKind.Rectangle -> {
                    val pad = 0.045f
                    if (normTouch.x in (shape.minX - pad)..(shape.maxX + pad) &&
                        normTouch.y in (shape.minY - pad)..(shape.maxY + pad)
                    ) {
                        return shape to ArrowDragPart.BODY
                    }
                }
            }
        }
        return null
    }

    private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val abx = bx - ax
        val aby = by - ay
        val l2 = abx * abx + aby * aby
        if (l2 <= 1e-6f) return hypot((px - ax).toDouble(), (py - ay).toDouble()).toFloat()
        val t = (((px - ax) * abx + (py - ay) * aby) / l2).coerceIn(0f, 1f)
        val projX = ax + t * abx
        val projY = ay + t * aby
        return hypot((px - projX).toDouble(), (py - projY).toDouble()).toFloat()
    }

    fun decodeBounded(bytes: ByteArray, maxSide: Int = 2048): Bitmap {
        if (bytes.isEmpty()) error("Imagem vazia.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Não foi possível abrir esta imagem.")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: error("Não foi possível decodificar esta imagem.")
        return if (decoded.config == Bitmap.Config.ARGB_8888) decoded
        else decoded.copy(Bitmap.Config.ARGB_8888, false).also { if (it !== decoded) decoded.recycle() }
    }

    fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    fun flipBitmap(source: Bitmap, horizontal: Boolean, vertical: Boolean): Bitmap {
        if (!horizontal && !vertical) return source.copy(Bitmap.Config.ARGB_8888, false)
        val matrix = Matrix().apply {
            postScale(if (horizontal) -1f else 1f, if (vertical) -1f else 1f)
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    fun cropBitmap(source: Bitmap, crop: NormalizedRect): Bitmap {
        val safe = crop.clamped()
        val x = (safe.left * source.width).roundToInt().coerceIn(0, max(0, source.width - 1))
        val y = (safe.top * source.height).roundToInt().coerceIn(0, max(0, source.height - 1))
        val w = (safe.width * source.width).roundToInt().coerceIn(1, source.width - x)
        val h = (safe.height * source.height).roundToInt().coerceIn(1, source.height - y)
        return Bitmap.createBitmap(source, x, y, w, h)
    }

    /** Optional cutout pipeline ready for future sticker creator integration. */
    fun applyStickerCutout(source: Bitmap, spec: StickerCutoutSpec): Bitmap {
        val size = spec.outputSizePx.coerceIn(64, 1024)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val baseScale = max(size.toFloat() / source.width, size.toFloat() / source.height)
        val dw = source.width * baseScale
        val dh = source.height * baseScale
        val dst = RectF((size - dw) / 2f, (size - dh) / 2f, (size + dw) / 2f, (size + dh) / 2f)
        canvas.drawBitmap(source, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        if (spec.shape != StickerCutoutShape.None) {
            val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val mCanvas = Canvas(mask)
            val mPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            val inset = if (spec.whiteBorder) size * 0.028f else size * 0.008f
            val r = RectF(inset, inset, size - inset, size - inset)
            when (spec.shape) {
                StickerCutoutShape.Circle -> mCanvas.drawOval(r, mPaint)
                StickerCutoutShape.RoundedSquare -> mCanvas.drawRoundRect(r, size * 0.095f, size * 0.095f, mPaint)
                StickerCutoutShape.Square -> mCanvas.drawRect(r, mPaint)
                StickerCutoutShape.None -> Unit
            }
            val xfer = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
            canvas.drawBitmap(mask, 0f, 0f, xfer)
            mask.recycle()
            if (spec.whiteBorder) {
                val bPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.STROKE
                    strokeWidth = size * 0.028f
                }
                when (spec.shape) {
                    StickerCutoutShape.Circle -> canvas.drawOval(r, bPaint)
                    StickerCutoutShape.RoundedSquare -> canvas.drawRoundRect(r, size * 0.095f, size * 0.095f, bPaint)
                    StickerCutoutShape.Square -> canvas.drawRect(r, bPaint)
                    StickerCutoutShape.None -> Unit
                }
            }
        }
        return out
    }

    /** Renders strokes, shapes and text layers permanently onto a fresh ARGB_8888 bitmap. */
    fun renderComposite(source: Bitmap, state: EditorState): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        if (state.strokes.isEmpty() && state.shapes.isEmpty() && state.texts.isEmpty()) return output

        val canvas = Canvas(output)
        val w = output.width.toFloat()
        val h = output.height.toFloat()
        val minDim = min(w, h)
        val unitScale = max(1f, minDim / 360f)

        // 1. Freehand strokes
        for (stroke in state.strokes) {
            if (stroke.points.isEmpty()) continue
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = stroke.colorArgb
                strokeWidth = max(2f, stroke.strokeWidthDp * unitScale * if (stroke.isHighlighter) 2.2f else 1f)
                if (stroke.isHighlighter) alpha = 105
            }
            val path = Path()
            val first = stroke.points.first()
            path.moveTo(first.x * w, first.y * h)
            if (stroke.points.size == 1) {
                path.lineTo(first.x * w + 0.5f, first.y * h + 0.5f)
            } else {
                for (i in 1 until stroke.points.size) {
                    val p = stroke.points[i]
                    path.lineTo(p.x * w, p.y * h)
                }
            }
            canvas.drawPath(path, paint)
        }

        // 2. Interactive shapes & arrows
        for (shape in state.shapes) {
            val strokePx = max(2f, shape.strokeWidthDp * unitScale)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = shape.colorArgb
                style = if (shape.isFilled) Paint.Style.FILL else Paint.Style.STROKE
                strokeWidth = strokePx
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            when (shape.kind) {
                EditorShapeKind.Circle -> {
                    val cx = shape.startX * w
                    val cy = shape.startY * h
                    val rad = max(strokePx * 2f, hypot(((shape.endX - shape.startX) * w).toDouble(), ((shape.endY - shape.startY) * h).toDouble()).toFloat())
                    canvas.drawCircle(cx, cy, rad, paint)
                }
                EditorShapeKind.Rectangle -> {
                    canvas.drawRect(shape.minX * w, shape.minY * h, shape.maxX * w, shape.maxY * h, paint)
                }
                EditorShapeKind.Arrow -> {
                    val sx = shape.startX * w
                    val sy = shape.startY * h
                    val ex = shape.endX * w
                    val ey = shape.endY * h
                    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = shape.colorArgb
                        style = Paint.Style.STROKE
                        strokeWidth = strokePx * 1.25f
                        strokeCap = Paint.Cap.ROUND
                    }
                    canvas.drawLine(sx, sy, ex, ey, linePaint)
                    val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                    val headLen = max(18f, strokePx * 4.2f)
                    val headPath = Path().apply {
                        moveTo(ex, ey)
                        lineTo((ex - headLen * cos(angle - Math.PI / 6.0)).toFloat(), (ey - headLen * sin(angle - Math.PI / 6.0)).toFloat())
                        lineTo((ex - headLen * cos(angle + Math.PI / 6.0)).toFloat(), (ey - headLen * sin(angle + Math.PI / 6.0)).toFloat())
                        close()
                    }
                    val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = shape.colorArgb
                        style = Paint.Style.FILL
                    }
                    canvas.drawPath(headPath, headPaint)
                }
            }
        }

        // 3. Text overlays
        for (item in state.texts) {
            val content = item.text.trim()
            if (content.isEmpty()) continue
            val fontPx = max(14f, item.fontSizeSp * unitScale)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.SANS_SERIF, if (item.bold) Typeface.BOLD else Typeface.NORMAL)
                textSize = fontPx
                textAlign = Paint.Align.CENTER
                color = item.colorArgb
            }
            val lines = content.split("\n").take(6)
            val lineHeight = fontPx * 1.22f
            val maxLineW = lines.maxOf { fillPaint.measureText(it) }.coerceAtLeast(fontPx)
            val boxH = lines.size * lineHeight
            val padX = fontPx * 0.42f
            val padY = fontPx * 0.22f

            canvas.save()
            canvas.translate(item.x * w, item.y * h)
            if (item.rotationDeg != 0f) canvas.rotate(item.rotationDeg)
            if (item.scale != 1f) canvas.scale(item.scale, item.scale)

            item.backgroundColorArgb?.let { bg ->
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg }
                val rect = RectF(-maxLineW / 2f - padX, -boxH / 2f - padY, maxLineW / 2f + padX, boxH / 2f + padY)
                val rad = min(14f * unitScale, rect.height() / 3f)
                canvas.drawRoundRect(rect, rad, rad, bgPaint)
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
            val baselineShift = -(fm.ascent + fm.descent) / 2f
            lines.forEachIndexed { idx, line ->
                val ly = -boxH / 2f + lineHeight * (idx + 0.5f) + baselineShift
                strokePaint?.let { canvas.drawText(line, 0f, ly, it) }
                canvas.drawText(line, 0f, ly, fillPaint)
            }
            canvas.restore()
        }

        return output
    }

    /** Preserves PNG for PNG/WebP inputs (lossless) and encodes JPEG at quality 92 for JPEG inputs. */
    fun exportBytes(bitmap: Bitmap, sourceMimeType: String?): Pair<String, ByteArray> {
        val isJpeg = sourceMimeType.equals("image/jpeg", ignoreCase = true) ||
            sourceMimeType.equals("image/jpg", ignoreCase = true)
        val format = if (isJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
        val mime = if (isJpeg) "image/jpeg" else "image/png"
        val quality = if (isJpeg) 92 else 100
        val out = ByteArrayOutputStream().use { stream ->
            check(bitmap.compress(format, quality, stream)) { "Não foi possível exportar a imagem." }
            stream.toByteArray()
        }
        return mime to out
    }

    fun outputExtension(mimeType: String): String = when {
        mimeType.equals("image/jpeg", ignoreCase = true) -> "jpg"
        mimeType.equals("image/webp", ignoreCase = true) -> "webp"
        else -> "png"
    }
}

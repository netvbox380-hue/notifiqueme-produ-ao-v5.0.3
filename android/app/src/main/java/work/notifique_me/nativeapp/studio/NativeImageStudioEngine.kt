package work.notifique_me.nativeapp.studio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object NativeImageStudioEngine {

    /**
     * Exact 4x5 RGBA color matrix composition matching `shared/imageStudio.ts:composeStudioColorMatrix`.
     */
    fun composeColorMatrixArray(filter: StudioFilterId, adj: StudioAdjustments): FloatArray {
        var m = filter.matrix.copyOf()

        if (adj.brightness != 0) {
            val shift = (adj.brightness / 100f) * 128f
            m = multiplyMatrices(
                floatArrayOf(
                    1f, 0f, 0f, 0f, shift,
                    0f, 1f, 0f, 0f, shift,
                    0f, 0f, 1f, 0f, shift,
                    0f, 0f, 0f, 1f, 0f,
                ),
                m,
            )
        }

        if (adj.contrast != 0) {
            val scale = if (adj.contrast >= 0) 1f + adj.contrast / 100f else 1f + (adj.contrast / 100f) * 0.75f
            val translate = 128f * (1f - scale)
            m = multiplyMatrices(
                floatArrayOf(
                    scale, 0f, 0f, 0f, translate,
                    0f, scale, 0f, 0f, translate,
                    0f, 0f, scale, 0f, translate,
                    0f, 0f, 0f, 1f, 0f,
                ),
                m,
            )
        }

        if (adj.saturation != 0) {
            val s = max(0f, 1f + adj.saturation / 100f)
            val inv = 1f - s
            val r = 0.299f * inv
            val g = 0.587f * inv
            val b = 0.114f * inv
            m = multiplyMatrices(
                floatArrayOf(
                    r + s, g, b, 0f, 0f,
                    r, g + s, b, 0f, 0f,
                    r, g, b + s, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                m,
            )
        }

        if (adj.warmth != 0) {
            val w = adj.warmth / 100f
            val rScale = 1f + w * 0.16f
            val bScale = 1f - w * 0.16f
            val rShift = w * 14f
            val bShift = -w * 14f
            m = multiplyMatrices(
                floatArrayOf(
                    rScale, 0f, 0f, 0f, rShift,
                    0f, 1f, 0f, 0f, w * 4f,
                    0f, 0f, bScale, 0f, bShift,
                    0f, 0f, 0f, 1f, 0f,
                ),
                m,
            )
        }

        val alpha = (adj.opacity / 100f).coerceIn(0.1f, 1f)
        if (alpha < 1f) {
            m = multiplyMatrices(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, alpha, 0f,
                ),
                m,
            )
        }

        return m
    }

    private fun multiplyMatrices(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (row in 0 until 4) {
            val r = row * 5
            for (col in 0 until 4) {
                out[r + col] =
                    a[r] * b[col] +
                    a[r + 1] * b[5 + col] +
                    a[r + 2] * b[10 + col] +
                    a[r + 3] * b[15 + col]
            }
            out[r + 4] =
                a[r] * b[4] +
                a[r + 1] * b[9] +
                a[r + 2] * b[14] +
                a[r + 3] * b[19] +
                a[r + 4]
        }
        return out
    }

    /** Safely decodes arbitrary image bytes while bounding memory footprint. */
    fun decodeBoundedBitmap(bytes: ByteArray, maxSide: Int = STUDIO_MAX_DIMENSION): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun makeThumbnailBytes(sourceBytes: ByteArray, maxSide: Int = 320): ByteArray? {
        val decoded = decodeBoundedBitmap(sourceBytes, maxSide) ?: return null
        return try {
            val longest = max(decoded.width, decoded.height)
            val thumb = if (longest > maxSide) {
                val scale = maxSide.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    decoded,
                    max(1, (decoded.width * scale).roundToInt()),
                    max(1, (decoded.height * scale).roundToInt()),
                    true,
                )
            } else {
                decoded
            }
            val out = ByteArrayOutputStream()
            thumb.compress(Bitmap.CompressFormat.PNG, 90, out)
            if (thumb !== decoded) thumb.recycle()
            out.toByteArray()
        } finally {
            decoded.recycle()
        }
    }

    fun sampleCornerColor(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.WHITE
        val pts = listOf(
            bitmap.getPixel(0, 0),
            bitmap.getPixel(w - 1, 0),
            bitmap.getPixel(0, h - 1),
            bitmap.getPixel(w - 1, h - 1),
        )
        val r = pts.sumOf { Color.red(it) } / pts.size
        val g = pts.sumOf { Color.green(it) } / pts.size
        val b = pts.sumOf { Color.blue(it) } / pts.size
        return Color.rgb(r, g, b)
    }

    /** Exact parity with PWA `applyChromaKeyAlpha`. */
    fun applyChromaKeyAlpha(pixels: IntArray, targetColorArgb: Int, tolerance: Int) {
        if (tolerance <= 0) return
        val tr = Color.red(targetColorArgb)
        val tg = Color.green(targetColorArgb)
        val tb = Color.blue(targetColorArgb)
        val maxDist = (tolerance / 100.0) * 260.0
        val feather = max(12.0, maxDist * 0.25)

        for (i in pixels.indices) {
            val px = pixels[i]
            val a = Color.alpha(px)
            if (a == 0) continue
            val dr = Color.red(px) - tr
            val dg = Color.green(px) - tg
            val db = Color.blue(px) - tb
            val dist = sqrt((dr * dr + dg * dg + db * db).toDouble())
            if (dist <= maxDist) {
                pixels[i] = px and 0x00FFFFFF
            } else if (dist < maxDist + feather) {
                val ratio = ((dist - maxDist) / feather).coerceIn(0.0, 1.0)
                val newAlpha = (a * ratio).roundToInt().coerceIn(0, 255)
                pixels[i] = (newAlpha shl 24) or (px and 0x00FFFFFF)
            }
        }
    }

    fun applySharpen(pixels: IntArray, width: Int, height: Int, amount: Int) {
        if (amount <= 0 || width < 3 || height < 3) return
        val strength = (amount / 100f) * 1.4f
        val src = pixels.copyOf()
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val c = src[idx]
                val a = Color.alpha(c)
                if (a == 0) continue
                val left = src[idx - 1]
                val right = src[idx + 1]
                val up = src[idx - width]
                val down = src[idx + width]

                fun sharpChannel(extract: (Int) -> Int): Int {
                    val center = extract(c).toFloat()
                    val avg = (extract(left) + extract(right) + extract(up) + extract(down)) * 0.25f
                    return (center + (center - avg) * strength).roundToInt().coerceIn(0, 255)
                }

                pixels[idx] = Color.argb(
                    a,
                    sharpChannel(Color::red),
                    sharpChannel(Color::green),
                    sharpChannel(Color::blue),
                )
            }
        }
    }

    fun applyFastBlur(bitmap: Bitmap, blurAmount: Int): Bitmap {
        if (blurAmount <= 0) return bitmap
        val factor = (1f - (blurAmount / 100f) * 0.82f).coerceIn(0.15f, 0.9f)
        val smallW = max(4, (bitmap.width * factor).roundToInt())
        val smallH = max(4, (bitmap.height * factor).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
        val blurred = Bitmap.createScaledBitmap(small, bitmap.width, bitmap.height, true)
        small.recycle()
        return blurred
    }

    fun buildCutoutPath(shape: StudioCutoutShape, width: Int, height: Int, inset: Float = 0f): Path {
        val path = Path()
        val left = inset
        val top = inset
        val w = max(4f, width - inset * 2f)
        val h = max(4f, height - inset * 2f)
        val cx = left + w / 2f
        val cy = top + h / 2f
        val r = min(w, h) / 2f

        when (shape) {
            StudioCutoutShape.Circle -> path.addCircle(cx, cy, r, Path.Direction.CW)
            StudioCutoutShape.Rounded -> {
                val rad = min(w, h) * 0.22f
                path.addRoundRect(RectF(left, top, left + w, top + h), rad, rad, Path.Direction.CW)
            }
            StudioCutoutShape.Heart -> {
                val topY = top + h * 0.30f
                path.moveTo(cx, top + h * 0.94f)
                path.cubicTo(
                    left + w * 0.05f, top + h * 0.65f,
                    left, top + h * 0.34f,
                    left + w * 0.26f, top + h * 0.14f,
                )
                path.cubicTo(
                    left + w * 0.42f, top + h * 0.02f,
                    cx, top + h * 0.14f,
                    cx, topY,
                )
                path.cubicTo(
                    cx, top + h * 0.14f,
                    left + w * 0.58f, top + h * 0.02f,
                    left + w * 0.74f, top + h * 0.14f,
                )
                path.cubicTo(
                    left + w, top + h * 0.34f,
                    left + w * 0.95f, top + h * 0.65f,
                    cx, top + h * 0.94f,
                )
                path.close()
            }
            StudioCutoutShape.Star -> {
                val spikes = 5
                val outerR = r * 0.96f
                val innerR = r * 0.44f
                for (i in 0 until spikes * 2) {
                    val angle = (PI / spikes) * i - PI / 2.0
                    val rad = if (i % 2 == 0) outerR else innerR
                    val px = cx + (cos(angle) * rad).toFloat()
                    val py = cy + (sin(angle) * rad).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            StudioCutoutShape.Badge -> {
                val teeth = 16
                val outerR = r * 0.96f
                val innerR = r * 0.84f
                for (i in 0 until teeth * 2) {
                    val angle = (PI / teeth) * i - PI / 2.0
                    val rad = if (i % 2 == 0) outerR else innerR
                    val px = cx + (cos(angle) * rad).toFloat()
                    val py = cy + (sin(angle) * rad).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            StudioCutoutShape.None -> path.addRect(left, top, left + w, top + h, Path.Direction.CW)
        }
        return path
    }

    fun renderDocument(
        doc: StudioDocumentState,
        bitmapsByKey: Map<String, Bitmap>,
        previewMaxSide: Int? = null,
        selectedLayerId: String? = null,
        forceOpaqueBg: Boolean = false,
    ): Bitmap {
        val (fullW, fullH) = computeStudioCanvasSize(doc)
        var width = fullW
        var height = fullH
        if (previewMaxSide != null && max(width, height) > previewMaxSide) {
            val scale = previewMaxSide.toFloat() / max(width, height).toFloat()
            width = max(64, (width * scale).roundToInt())
            height = max(64, (height * scale).roundToInt())
        }

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val opaque = forceOpaqueBg || !doc.transparentBackground
        if (opaque) {
            canvas.drawColor(doc.canvasBgColorArgb)
        }

        // Base subject image processing
        val baseBmp = doc.baseAssetKey?.let { bitmapsByKey[it] }
        if (baseBmp != null && !baseBmp.isRecycled) {
            val subject = renderBaseSubject(doc, baseBmp, width, height)
            canvas.drawBitmap(subject, 0f, 0f, null)
            subject.recycle()
        }

        // Composition layers in z-order
        for (layer in doc.layers) {
            if (!layer.visible) continue
            when (layer) {
                is StudioLayer.TextLayer -> drawTextLayer(canvas, layer, width, height)
                is StudioLayer.ImageLayer -> drawImageLayer(canvas, layer, bitmapsByKey, width, height)
                is StudioLayer.StickerLayer -> drawStickerLayer(canvas, layer, bitmapsByKey, width, height)
            }
        }

        // Non-eraser paint strokes
        drawStrokes(canvas, doc.strokes, width, height, eraserOnly = false)

        // Selection frame cue in interactive preview
        if (selectedLayerId != null) {
            val selected = doc.layers.firstOrNull { it.id == selectedLayerId && it.visible }
            if (selected != null) {
                canvas.save()
                canvas.translate(selected.x * width, selected.y * height)
                canvas.rotate(selected.rotation)
                val box = min(width, height) * 0.28f * selected.scale
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = 0xFFEF4444.toInt()
                    strokeWidth = max(2f, width / 200f)
                }
                canvas.drawRect(-box / 2f, -box / 2f, box / 2f, box / 2f, paint)
                canvas.restore()
            }
        }

        return output
    }

    private fun renderBaseSubject(
        doc: StudioDocumentState,
        baseBmp: Bitmap,
        width: Int,
        height: Int,
    ): Bitmap {
        // 1. Orient (rotation90 + flips)
        val orientMatrix = Matrix().apply {
            if (doc.flipH || doc.flipV) {
                postScale(if (doc.flipH) -1f else 1f, if (doc.flipV) -1f else 1f)
            }
            if (doc.rotation90 != 0) {
                postRotate(doc.rotation90.toFloat())
            }
        }
        val oriented = Bitmap.createBitmap(baseBmp, 0, 0, baseBmp.width, baseBmp.height, orientMatrix, true)

        // 2. Crop bounds
        val sx = (doc.crop.x * oriented.width).roundToInt().coerceIn(0, max(0, oriented.width - 1))
        val sy = (doc.crop.y * oriented.height).roundToInt().coerceIn(0, max(0, oriented.height - 1))
        val sw = (doc.crop.width * oriented.width).roundToInt().coerceIn(1, oriented.width - sx)
        val sh = (doc.crop.height * oriented.height).roundToInt().coerceIn(1, oriented.height - sy)

        val subject = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val sCanvas = Canvas(subject)
        val scaleRatio = width / 512f
        val borderInset = if (doc.stickerBorderWidth > 0) ((doc.stickerBorderWidth + 4) * scaleRatio) else 0f
        val innerW = max(32f, width - borderInset * 2f)
        val innerH = max(32f, height - borderInset * 2f)

        val cropRatio = sw.toFloat() / sh.toFloat()
        val targetRatio = innerW / innerH
        var drawW = innerW
        var drawH = innerH
        if (doc.mode == StudioMode.Sticker) {
            if (cropRatio > targetRatio) drawH = innerW / cropRatio
            else drawW = innerH * cropRatio
        }

        val colorPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(composeColorMatrixArray(doc.filter, doc.adjustments)))
        }

        sCanvas.save()
        sCanvas.translate(width / 2f, height / 2f)
        if (doc.fineRotation != 0f) sCanvas.rotate(doc.fineRotation)
        val srcRect = Rect(sx, sy, sx + sw, sy + sh)
        val dstRect = RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
        sCanvas.drawBitmap(oriented, srcRect, dstRect, colorPaint)
        sCanvas.restore()
        if (oriented !== baseBmp) oriented.recycle()

        var working = subject

        // 3. Optional Blur
        if (doc.adjustments.blur > 0) {
            val blurred = applyFastBlur(working, doc.adjustments.blur)
            if (blurred !== working) {
                working.recycle()
                working = blurred
            }
        }

        // 4. Pixel ops: sharpen + chroma key background removal
        if (doc.adjustments.sharpness > 0 || doc.bgRemoveEnabled) {
            val pixels = IntArray(width * height)
            working.getPixels(pixels, 0, width, 0, 0, width, height)
            if (doc.adjustments.sharpness > 0) {
                applySharpen(pixels, width, height, doc.adjustments.sharpness)
            }
            if (doc.bgRemoveEnabled) {
                applyChromaKeyAlpha(pixels, doc.bgRemoveColorArgb, doc.bgRemoveTolerance)
            }
            working.setPixels(pixels, 0, width, 0, 0, width, height)
        }

        // 5. Cutout mask
        if (doc.cutoutShape != StudioCutoutShape.None) {
            val masked = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val mCanvas = Canvas(masked)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            mCanvas.drawPath(buildCutoutPath(doc.cutoutShape, width, height, borderInset), maskPaint)
            val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            }
            mCanvas.drawBitmap(working, 0f, 0f, xferPaint)
            working.recycle()
            working = masked
        }

        // 6. Manual pixel-alpha eraser strokes
        if (doc.strokes.any { it.tool == StudioDrawTool.Eraser }) {
            val eCanvas = Canvas(working)
            drawStrokes(eCanvas, doc.strokes, width, height, eraserOnly = true)
        }

        // 7. Sticker outline border & drop shadow
        if (doc.stickerBorderWidth > 0 || doc.stickerShadow) {
            val styled = renderStickerOutlineAndShadow(
                subject = working,
                borderWidth = doc.stickerBorderWidth,
                borderColorArgb = doc.stickerBorderColorArgb,
                shadow = doc.stickerShadow,
            )
            working.recycle()
            working = styled
        }

        return working
    }

    private fun renderStickerOutlineAndShadow(
        subject: Bitmap,
        borderWidth: Int,
        borderColorArgb: Int,
        shadow: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(subject.width, subject.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = subject.width / 512f

        if (shadow) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = PorterDuffColorFilter(0x66000000, PorterDuff.Mode.SRC_IN)
            }
            canvas.drawBitmap(subject, 0f, max(2f, 5f * scale), shadowPaint)
        }

        if (borderWidth > 0) {
            val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = PorterDuffColorFilter(borderColorArgb, PorterDuff.Mode.SRC_IN)
            }
            val radius = max(1f, borderWidth * scale)
            val steps = 16
            for (i in 0 until steps) {
                val angle = (2.0 * PI * i) / steps
                canvas.drawBitmap(
                    subject,
                    (cos(angle) * radius).toFloat(),
                    (sin(angle) * radius).toFloat(),
                    tintPaint,
                )
            }
        }

        canvas.drawBitmap(subject, 0f, 0f, null)
        return out
    }

    private fun drawStrokes(
        canvas: Canvas,
        strokes: List<StudioStroke>,
        width: Int,
        height: Int,
        eraserOnly: Boolean,
    ) {
        val scale = width / 512f
        for (stroke in strokes) {
            val isEraser = stroke.tool == StudioDrawTool.Eraser
            if (eraserOnly && !isEraser) continue
            if (!eraserOnly && isEraser) continue
            if (stroke.points.isEmpty()) continue

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = when (stroke.tool) {
                    StudioDrawTool.Highlighter -> max(6f, stroke.size * scale * 1.8f)
                    else -> max(2f, stroke.size * scale)
                }
                if (isEraser) {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    color = Color.TRANSPARENT
                } else {
                    color = stroke.colorArgb
                    val effectiveAlpha = if (stroke.tool == StudioDrawTool.Highlighter) {
                        min(0.45f, stroke.opacity)
                    } else {
                        stroke.opacity
                    }
                    alpha = (effectiveAlpha * 255f).roundToInt().coerceIn(0, 255)
                }
            }

            val path = Path()
            val first = stroke.points.first()
            path.moveTo(first.x * width, first.y * height)
            if (stroke.points.size == 1) {
                path.lineTo(first.x * width + 0.5f, first.y * height + 0.5f)
            } else {
                for (i in 1 until stroke.points.size) {
                    val pt = stroke.points[i]
                    path.lineTo(pt.x * width, pt.y * height)
                }
            }
            canvas.drawPath(path, paint)
        }
    }

    private fun drawTextLayer(canvas: Canvas, layer: StudioLayer.TextLayer, width: Int, height: Int) {
        val text = layer.text.trim()
        if (text.isEmpty()) return
        val scaleFactor = width / 512f
        val fontPx = max(12f, layer.fontSize * scaleFactor)
        val baseTypeface = when (layer.fontFamily) {
            StudioFontFamily.Serif -> Typeface.SERIF
            StudioFontFamily.Mono -> Typeface.MONOSPACE
            StudioFontFamily.Sans -> Typeface.SANS_SERIF
        }
        val typeface = Typeface.create(baseTypeface, if (layer.bold) Typeface.BOLD else Typeface.NORMAL)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = fontPx
            textAlign = Paint.Align.CENTER
            color = layer.colorArgb
            alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
        }

        val lines = text.split("\n")
        val lineHeight = fontPx * 1.25f
        val maxLineW = lines.maxOf { fillPaint.measureText(it) }.coerceAtLeast(fontPx)
        val boxH = lines.size * lineHeight
        val padX = fontPx * 0.45f
        val padY = fontPx * 0.25f

        canvas.save()
        canvas.translate(layer.x * width, layer.y * height)
        canvas.rotate(layer.rotation)
        canvas.scale(layer.scale, layer.scale)

        layer.bgColorArgb?.let { bg ->
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bg
                alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
            }
            val rect = RectF(
                -maxLineW / 2f - padX,
                -boxH / 2f - padY,
                maxLineW / 2f + padX,
                boxH / 2f + padY,
            )
            val rad = min(18f * scaleFactor, rect.height() / 3f)
            canvas.drawRoundRect(rect, rad, rad, bgPaint)
        }

        val strokePaint = layer.strokeColorArgb?.let { strokeCol ->
            Paint(fillPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, fontPx * 0.14f)
                strokeJoin = Paint.Join.ROUND
                color = strokeCol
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

    private fun drawImageLayer(
        canvas: Canvas,
        layer: StudioLayer.ImageLayer,
        bitmapsByKey: Map<String, Bitmap>,
        width: Int,
        height: Int,
    ) {
        val bmp = bitmapsByKey[layer.assetKey] ?: return
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return

        canvas.save()
        canvas.translate(layer.x * width, layer.y * height)
        canvas.rotate(layer.rotation)
        canvas.scale(
            if (layer.flipH) -layer.scale else layer.scale,
            if (layer.flipV) -layer.scale else layer.scale,
        )
        val targetMax = min(width, height) * 0.45f
        val ratio = bmp.width.toFloat() / bmp.height.toFloat()
        val drawW = if (ratio >= 1f) targetMax else targetMax * ratio
        val drawH = if (ratio >= 1f) targetMax / ratio else targetMax
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawBitmap(bmp, null, RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f), paint)
        canvas.restore()
    }

    private fun drawStickerLayer(
        canvas: Canvas,
        layer: StudioLayer.StickerLayer,
        bitmapsByKey: Map<String, Bitmap>,
        width: Int,
        height: Int,
    ) {
        canvas.save()
        canvas.translate(layer.x * width, layer.y * height)
        canvas.rotate(layer.rotation)
        canvas.scale(layer.scale, layer.scale)

        val bmp = layer.assetKey?.let { bitmapsByKey[it] }
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val targetMax = min(width, height) * 0.45f
            val ratio = bmp.width.toFloat() / bmp.height.toFloat()
            val drawW = if (ratio >= 1f) targetMax else targetMax * ratio
            val drawH = if (ratio >= 1f) targetMax / ratio else targetMax
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
            }
            canvas.drawBitmap(bmp, null, RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f), paint)
        } else if (!layer.emoji.isNullOrBlank()) {
            val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = min(width, height) * 0.24f
                textAlign = Paint.Align.CENTER
                alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
            }
            val fm = emojiPaint.fontMetrics
            val baseline = -(fm.ascent + fm.descent) / 2f
            canvas.drawText(layer.emoji, 0f, baseline, emojiPaint)
        }
        canvas.restore()
    }

    @Suppress("DEPRECATION")
    fun exportBitmap(bitmap: Bitmap, format: StudioExportFormat, quality: Int): ByteArray {
        val q = quality.coerceIn(60, 100)
        val out = ByteArrayOutputStream()
        val compressFormat = when (format) {
            StudioExportFormat.Png -> Bitmap.CompressFormat.PNG
            StudioExportFormat.Jpeg -> Bitmap.CompressFormat.JPEG
            StudioExportFormat.Webp -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (q >= 98) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
        }
        val ok = bitmap.compress(compressFormat, q, out)
        check(ok && out.size() > 0) { "Falha ao codificar imagem no formato ${format.label}" }
        return out.toByteArray()
    }

    fun saveExportToGallery(
        context: Context,
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): Result<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Notifique-me")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Não foi possível criar arquivo na galeria.")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("Não foi possível gravar na galeria.")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (err: Exception) {
                resolver.delete(uri, null, null)
                throw err
            }
            "Imagem salva em Pictures/Notifique-me/$filename"
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val targetDir = File(dir, "Notifique-me").apply { mkdirs() }
            val file = File(targetDir, filename)
            file.writeBytes(bytes)
            "Imagem salva em ${file.name}"
        }
    }
}

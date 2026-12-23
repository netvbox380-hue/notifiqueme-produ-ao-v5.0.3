package work.notifique_me.nativeapp.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageEditorEngineTest {

    private fun makeQuadrantBitmap(w: Int = 200, h: Int = 100): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val color = when {
                    x < w / 2 && y < h / 2 -> Color.RED
                    x >= w / 2 && y < h / 2 -> Color.GREEN
                    x < w / 2 && y >= h / 2 -> Color.BLUE
                    else -> Color.YELLOW
                }
                bmp.setPixel(x, y, color)
            }
        }
        return bmp
    }

    @Test
    fun freeCropSupportsAllEightHandlesCenterMoveAndClamping() {
        val initial = NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f)

        // Move center right & down, clamped cleanly within [0, 1]
        val moved = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.CENTER, 0.5f, 0.5f, 1f, EditorCropRatio.Free)
        assertEquals(0.4f, moved.left, 0.001f)
        assertEquals(1.0f, moved.right, 0.001f)
        assertEquals(0.4f, moved.top, 0.001f)
        assertEquals(1.0f, moved.bottom, 0.001f)

        // Drag each edge & corner
        assertEquals(0.1f, ImageEditorEngine.dragCropRect(initial, EditorCropHandle.LEFT, -0.1f, 0f, 1f, EditorCropRatio.Free).left, 0.001f)
        assertEquals(0.9f, ImageEditorEngine.dragCropRect(initial, EditorCropHandle.RIGHT, 0.1f, 0f, 1f, EditorCropRatio.Free).right, 0.001f)
        assertEquals(0.1f, ImageEditorEngine.dragCropRect(initial, EditorCropHandle.TOP, 0f, -0.1f, 1f, EditorCropRatio.Free).top, 0.001f)
        assertEquals(0.9f, ImageEditorEngine.dragCropRect(initial, EditorCropHandle.BOTTOM, 0f, 0.1f, 1f, EditorCropRatio.Free).bottom, 0.001f)

        val tl = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.TOP_LEFT, -0.1f, -0.1f, 1f, EditorCropRatio.Free)
        assertEquals(0.1f, tl.left, 0.001f)
        assertEquals(0.1f, tl.top, 0.001f)

        val tr = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.TOP_RIGHT, 0.1f, -0.1f, 1f, EditorCropRatio.Free)
        assertEquals(0.9f, tr.right, 0.001f)
        assertEquals(0.1f, tr.top, 0.001f)

        val bl = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.BOTTOM_LEFT, -0.1f, 0.1f, 1f, EditorCropRatio.Free)
        assertEquals(0.1f, bl.left, 0.001f)
        assertEquals(0.9f, bl.bottom, 0.001f)

        val br = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.BOTTOM_RIGHT, 0.1f, 0.1f, 1f, EditorCropRatio.Free)
        assertEquals(0.9f, br.right, 0.001f)
        assertEquals(0.9f, br.bottom, 0.001f)

        // Minimum size enforcement prevents inversion
        val tiny = ImageEditorEngine.dragCropRect(initial, EditorCropHandle.LEFT, 0.9f, 0f, 1f, EditorCropRatio.Free, minFrac = 0.1f)
        assertTrue(tiny.width >= 0.099f)
    }

    @Test
    fun aspectRatioLockedCropPreservesExactRatioForEveryPreset() {
        val imageW = 1600
        val imageH = 900
        val aspect = imageW.toFloat() / imageH.toFloat()

        listOf(
            EditorCropRatio.Square,
            EditorCropRatio.Portrait,
            EditorCropRatio.FourThree,
            EditorCropRatio.Landscape,
            EditorCropRatio.Story,
        ).forEach { ratio ->
            val init = ImageEditorEngine.initialCropRect(imageW, imageH, ratio)
            val initRatio = (init.width * aspect) / init.height
            assertEquals("Initial ratio mismatch for ${ratio.label}", ratio.ratio!!, initRatio, 0.02f)

            val dragged = ImageEditorEngine.dragCropRect(init, EditorCropHandle.BOTTOM_RIGHT, -0.12f, -0.12f, aspect, ratio)
            val draggedRatio = (dragged.width * aspect) / dragged.height
            assertEquals("Dragged ratio mismatch for ${ratio.label}", ratio.ratio!!, draggedRatio, 0.02f)
            assertTrue(dragged.left >= 0f && dragged.right <= 1f && dragged.top >= 0f && dragged.bottom <= 1f)
        }
    }

    @Test
    fun viewportZoomAndCoordinateTransformsRoundTripAccurately() {
        val cw = 400f
        val ch = 600f
        val baseRect = ImageEditorEngine.computeBaseImageRect(cw, ch, 200, 100)
        assertEquals(400f, baseRect.width(), 0.5f)
        assertEquals(200f, baseRect.height(), 0.5f)

        val scale = 2.4f
        val offset = ImageEditorEngine.clampViewportOffset(Offset(999f, -999f), scale, cw, ch)
        assertEquals((cw * (scale - 1f)) / 2f, offset.x, 0.5f)
        assertEquals(-(ch * (scale - 1f)) / 2f, offset.y, 0.5f)

        val targetNorm = NormalizedPoint(0.25f, 0.75f)
        val screen = ImageEditorEngine.imageNormToScreen(targetNorm, baseRect, scale, offset, cw, ch)
        val roundTrip = ImageEditorEngine.screenToImageNorm(screen, baseRect, scale, offset, cw, ch)
        assertEquals(targetNorm.x, roundTrip.x, 0.002f)
        assertEquals(targetNorm.y, roundTrip.y, 0.002f)
    }

    @Test
    fun rotateAndFlipTransformPixelsAccurately() {
        val src = makeQuadrantBitmap(200, 100)

        val rot90 = ImageEditorEngine.rotateBitmap(src, 90f)
        assertEquals(100, rot90.width)
        assertEquals(200, rot90.height)
        // Top-left (RED) rotates to top-right
        assertEquals(Color.RED, rot90.getPixel(rot90.width - 5, 5))

        val rotNeg90 = ImageEditorEngine.rotateBitmap(src, -90f)
        assertEquals(100, rotNeg90.width)
        assertEquals(200, rotNeg90.height)
        assertEquals(Color.RED, rotNeg90.getPixel(5, rotNeg90.height - 5))

        val flipH = ImageEditorEngine.flipBitmap(src, horizontal = true, vertical = false)
        assertEquals(Color.GREEN, flipH.getPixel(5, 5))
        assertEquals(Color.RED, flipH.getPixel(flipH.width - 5, 5))

        val flipV = ImageEditorEngine.flipBitmap(src, horizontal = false, vertical = true)
        assertEquals(Color.BLUE, flipV.getPixel(5, 5))
        assertEquals(Color.RED, flipV.getPixel(5, flipV.height - 5))

        val cropped = ImageEditorEngine.cropBitmap(src, NormalizedRect(0f, 0f, 0.5f, 0.5f))
        assertEquals(100, cropped.width)
        assertEquals(50, cropped.height)
        assertEquals(Color.RED, cropped.getPixel(10, 10))

        src.recycle()
        rot90.recycle()
        rotNeg90.recycle()
        flipH.recycle()
        flipV.recycle()
        cropped.recycle()
    }

    @Test
    fun compositesTextShapesArrowAndStrokesAndExportsHighQuality() {
        val base = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        val arrow = EditorShape(
            kind = EditorShapeKind.Arrow,
            startX = 0.2f,
            startY = 0.5f,
            endX = 0.8f,
            endY = 0.5f,
            colorArgb = Color.GREEN,
            isFilled = true,
            strokeWidthDp = 6f,
        )
        val rotated = arrow.rotatedArrow(90f, 1f)
        assertEquals(90f, rotated.arrowAngleDegrees(1f), 1.5f)

        val state = EditorState(
            bitmapId = 0,
            texts = listOf(
                EditorTextItem(
                    text = "AVISO",
                    x = 0.5f,
                    y = 0.8f,
                    fontSizeSp = 30f,
                    colorArgb = Color.WHITE,
                    outlineColorArgb = Color.BLACK,
                    backgroundColorArgb = Color.RED,
                ),
            ),
            shapes = listOf(
                EditorShape(
                    kind = EditorShapeKind.Circle,
                    startX = 0.25f,
                    startY = 0.25f,
                    endX = 0.4f,
                    endY = 0.25f,
                    colorArgb = Color.CYAN,
                    isFilled = true,
                ),
                EditorShape(
                    kind = EditorShapeKind.Rectangle,
                    startX = 0.6f,
                    startY = 0.15f,
                    endX = 0.85f,
                    endY = 0.35f,
                    colorArgb = Color.YELLOW,
                    isFilled = false,
                ),
                arrow,
            ),
            strokes = listOf(
                EditorStroke(
                    points = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.9f, 0.1f)),
                    colorArgb = Color.MAGENTA,
                    strokeWidthDp = 6f,
                ),
                EditorStroke(
                    points = listOf(NormalizedPoint(0.1f, 0.65f), NormalizedPoint(0.9f, 0.65f)),
                    colorArgb = Color.YELLOW,
                    strokeWidthDp = 8f,
                    isHighlighter = true,
                ),
            ),
        )

        val composite = ImageEditorEngine.renderComposite(base, state)
        // Filled cyan circle center must be cyan
        assertEquals(Color.CYAN, composite.getPixel(60, 60))

        val (pngMime, pngBytes) = ImageEditorEngine.exportBytes(composite, "image/png")
        assertEquals("image/png", pngMime)
        assertTrue(pngBytes.size > 100)
        assertNotNull(BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size))

        val (jpgMime, jpgBytes) = ImageEditorEngine.exportBytes(composite, "image/jpeg")
        assertEquals("image/jpeg", jpgMime)
        assertEquals(0xFF.toByte(), jpgBytes[0])
        assertEquals(0xD8.toByte(), jpgBytes[1])

        // Sticker cutout future hook produces 512x512 transparent-corner circular PNG
        val sticker = ImageEditorEngine.applyStickerCutout(base, StickerCutoutSpec(StickerCutoutShape.Circle, whiteBorder = true, outputSizePx = 512))
        assertEquals(512, sticker.width)
        assertEquals(512, sticker.height)
        assertEquals(0, Color.alpha(sticker.getPixel(2, 2)))

        base.recycle()
        composite.recycle()
        sticker.recycle()
    }

    @Test
    fun undoRedoAndRestoreHistoryBehaveImmutably() {
        var history = EditorHistory(present = EditorState(bitmapId = 0))
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertFalse(history.present.isModified)

        val s1 = EditorState(bitmapId = 1, hasGeometricChanges = true)
        val s2 = s1.copy(texts = listOf(EditorTextItem(text = "Oi")))
        history = history.push(s1).push(s2)
        assertTrue(history.canUndo)
        assertTrue(history.present.isModified)
        assertEquals(1, history.present.texts.size)

        history = history.undo()
        assertEquals(1, history.present.bitmapId)
        assertTrue(history.present.texts.isEmpty())
        assertTrue(history.canRedo)

        history = history.redo()
        assertEquals(1, history.present.texts.size)

        // Restore original is also undoable
        history = history.push(EditorState(bitmapId = 0))
        assertFalse(history.present.isModified)
        history = history.undo()
        assertTrue(history.present.isModified)
        assertEquals(1, history.present.texts.size)
    }

    @Test
    fun autoBackgroundCutoutRemovesBorderAndAddsWhiteBorder() {
        val w = 64
        val h = 64
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val isSubject = x in 20..44 && y in 20..44
                src.setPixel(x, y, if (isSubject) Color.RED else Color.rgb(250, 250, 250))
            }
        }

        val removed = ImageEditorEngine.removeBackgroundAuto(src, tolerance = 30)
        assertEquals(0, Color.alpha(removed.getPixel(2, 2)))
        assertEquals(255, Color.alpha(removed.getPixel(32, 32)))
        assertEquals(Color.RED, removed.getPixel(32, 32))

        val sticker = ImageEditorEngine.applyStickerCutout(
            src,
            StickerCutoutSpec(
                shape = StickerCutoutShape.AutoBackground,
                whiteBorder = true,
                outputSizePx = 128,
                autoTolerance = 30,
            ),
        )
        assertEquals(128, sticker.width)
        assertEquals(128, sticker.height)
        assertEquals(0, Color.alpha(sticker.getPixel(2, 2)))
        assertEquals(255, Color.alpha(sticker.getPixel(64, 64)))

        src.recycle()
        removed.recycle()
        sticker.recycle()
    }

    @Test
    fun compositesStickerOverlaysAndBlurStrokes() {
        val base = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        // Checkerboard high-frequency pixels so blur visibly averages them
        for (y in 0 until 120) {
            for (x in 0 until 120) {
                base.setPixel(x, y, if ((x + y) % 2 == 0) Color.WHITE else Color.BLACK)
            }
        }
        val stickerBmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }
        val state = EditorState(
            strokes = listOf(
                EditorStroke(
                    points = listOf(NormalizedPoint(0.2f, 0.2f), NormalizedPoint(0.3f, 0.2f)),
                    colorArgb = Color.GRAY,
                    strokeWidthDp = 8f,
                    isBlur = true,
                ),
            ),
            stickers = listOf(
                EditorStickerOverlay(
                    stickerFileKey = "uploads/1/1/sticker.png",
                    stickerLabel = "Teste",
                    x = 0.7f,
                    y = 0.7f,
                    sizeFraction = 0.25f,
                ),
            ),
        )
        assertTrue(state.isModified)

        val composite = ImageEditorEngine.renderComposite(
            base,
            state,
            stickerBitmaps = mapOf("uploads/1/1/sticker.png" to stickerBmp),
        )
        // Sticker overlay draws solid green at (0.7 * 120, 0.7 * 120) = (84, 84)
        assertEquals(Color.GREEN, composite.getPixel(84, 84))
        // Mosaic blur replaces crisp black/white checkerboard with mid-gray average
        val blurred = composite.getPixel(24, 24)
        assertTrue("Expected blurred pixel to be gray-ish, got $blurred", Color.red(blurred) in 80..180)

        base.recycle()
        stickerBmp.recycle()
        composite.recycle()
    }
}

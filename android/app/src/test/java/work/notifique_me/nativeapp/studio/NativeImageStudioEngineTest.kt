package work.notifique_me.nativeapp.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
class NativeImageStudioEngineTest {

    private fun makeTestBitmap(w: Int = 128, h: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val isBorder = x < 16 || x >= w - 16 || y < 16 || y >= h - 16
                bmp.setPixel(x, y, if (isBorder) Color.WHITE else Color.rgb(220, 40, 40))
            }
        }
        return bmp
    }

    @Test
    fun nineFiltersMatchSharedContractAndComposeDeterministically() {
        assertEquals(9, StudioFilterId.entries.size)
        assertEquals(0.299f, StudioFilterId.BlackAndWhite.matrix[0], 0.0001f)
        assertEquals(0.393f, StudioFilterId.Sepia.matrix[0], 0.0001f)

        val composed = NativeImageStudioEngine.composeColorMatrixArray(
            StudioFilterId.Vivid,
            StudioAdjustments(brightness = 20, contrast = 10, saturation = 15, warmth = 10, opacity = 80),
        )
        assertEquals(20, composed.size)
        assertEquals(0.8f, composed[18], 0.01f)
    }

    @Test
    fun historyUndoRedoAndLayerOperationsWorkImmutably() {
        val initial = initialStudioDocument(StudioMode.Photo)
        var history = StudioHistoryState(present = initial)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        history = history.push(history.present.copy(rotation90 = 90, filter = StudioFilterId.Sepia))
        history = history.push(history.present.copy(flipH = true, cutoutShape = StudioCutoutShape.Circle))
        assertTrue(history.canUndo)
        assertEquals(90, history.present.rotation90)
        assertTrue(history.present.flipH)

        history = history.undo()
        assertFalse(history.present.flipH)
        assertEquals(StudioFilterId.Sepia, history.present.filter)
        assertTrue(history.canRedo)

        history = history.redo()
        assertTrue(history.present.flipH)

        val l1 = StudioLayer.TextLayer(id = "a", name = "A", text = "A")
        val l2 = StudioLayer.TextLayer(id = "b", name = "B", text = "B")
        val reordered = reorderStudioLayers(listOf(l1, l2), "a", moveUp = true)
        assertEquals(listOf("b", "a"), reordered.map { it.id })

        val (withDup, dupId) = duplicateStudioLayer(reordered, "b", "b-dup")
        assertEquals("b-dup", dupId)
        assertEquals(3, withDup.size)
    }

    @Test
    fun cropAndResizeCalculationsMatchSharedContract() {
        val sq = computeCropBoundsForAspect(1600, 800, StudioAspectRatio.Square)
        assertEquals(0.5f, sq.width, 0.001f)
        assertEquals(1.0f, sq.height, 0.001f)
        assertEquals(0.25f, sq.x, 0.001f)

        assertEquals(1080 to 540, computeOutputDimensions(2400, 1200, StudioResizePreset.Hd))
        assertEquals(512 to 512, computeOutputDimensions(800, 600, StudioResizePreset.Sticker))
        assertEquals(640 to 480, computeOutputDimensions(800, 600, StudioResizePreset.Custom, 640, 480))
    }

    @Test
    fun chromaKeyRemovesBackgroundAndPreservesForeground() {
        val pixels = intArrayOf(
            Color.argb(255, 255, 255, 255),
            Color.argb(255, 250, 251, 254),
            Color.argb(255, 220, 30, 30),
        )
        NativeImageStudioEngine.applyChromaKeyAlpha(pixels, Color.WHITE, 30)
        assertEquals(0, Color.alpha(pixels[0]))
        assertEquals(0, Color.alpha(pixels[1]))
        assertEquals(255, Color.alpha(pixels[2]))
    }

    @Test
    fun rendersAndExportsTransparentStickerPngWebpAndOpaqueJpeg() {
        val base = makeTestBitmap(128, 128)
        val doc = initialStudioDocument(StudioMode.Sticker).copy(
            baseAssetKey = "base",
            originalAssetKey = "base",
            baseWidth = 128,
            baseHeight = 128,
            transparentBackground = true,
            cutoutShape = StudioCutoutShape.Circle,
            bgRemoveEnabled = true,
            bgRemoveColorArgb = Color.WHITE,
            bgRemoveTolerance = 25,
            stickerBorderWidth = 6,
            stickerBorderColorArgb = Color.WHITE,
            stickerShadow = true,
            filter = StudioFilterId.Vivid,
            layers = listOf(
                StudioLayer.TextLayer(id = "t1", name = "VIP", text = "VIP"),
                StudioLayer.StickerLayer(id = "s1", name = "Promo", emoji = "🔥"),
            ),
            strokes = listOf(
                StudioStroke("p1", StudioDrawTool.Pen, Color.YELLOW, 8f, 1f, listOf(StudioPoint(0.2f, 0.2f), StudioPoint(0.8f, 0.8f))),
            ),
        )

        val rendered = NativeImageStudioEngine.renderDocument(doc, mapOf("base" to base))
        assertEquals(512, rendered.width)
        assertEquals(512, rendered.height)
        // Corner pixel outside circular sticker cutout must stay transparent!
        assertEquals(0, Color.alpha(rendered.getPixel(2, 2)))
        // Center pixel must remain opaque!
        assertTrue(Color.alpha(rendered.getPixel(256, 256)) > 200)

        // PNG export preserves transparency and valid PNG signature
        val pngBytes = NativeImageStudioEngine.exportBitmap(rendered, StudioExportFormat.Png, 100)
        assertEquals(0x89.toByte(), pngBytes[0])
        assertEquals(0x50.toByte(), pngBytes[1])
        assertEquals(0x4E.toByte(), pngBytes[2])
        assertEquals(0x47.toByte(), pngBytes[3])
        val decodedPng = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
        assertNotNull(decodedPng)
        assertEquals(512, decodedPng.width)
        assertEquals(0, Color.alpha(decodedPng.getPixel(2, 2)))

        // Thumbnail bytes helper produces decodable preview for composer
        val thumb = NativeImageStudioEngine.makeThumbnailBytes(pngBytes, 200)
        assertNotNull(thumb)
        val decodedThumb = BitmapFactory.decodeByteArray(thumb!!, 0, thumb.size)
        assertEquals(200, decodedThumb.width)

        // WebP export produces valid RIFF/WEBP header
        val webpBytes = NativeImageStudioEngine.exportBitmap(rendered, StudioExportFormat.Webp, 90)
        assertEquals('R'.code.toByte(), webpBytes[0])
        assertEquals('W'.code.toByte(), webpBytes[8])

        // JPEG export with opaque canvas produces valid JPEG SOI
        val opaqueBmp = NativeImageStudioEngine.renderDocument(doc, mapOf("base" to base), forceOpaqueBg = true)
        val jpgBytes = NativeImageStudioEngine.exportBitmap(opaqueBmp, StudioExportFormat.Jpeg, 90)
        assertEquals(0xFF.toByte(), jpgBytes[0])
        assertEquals(0xD8.toByte(), jpgBytes[1])

        base.recycle()
        rendered.recycle()
        opaqueBmp.recycle()
    }
}

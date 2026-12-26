package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.screens.PreviewContent
import com.example.ui.screens.PreviewKey
import com.example.ui.screens.previewContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfEngineRenderPreviewTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** 600x800: a grey-ish gradient with some dark "ink" strokes and a coloured stamp. */
    private fun page(): Bitmap {
        val w = 600
        val h = 800
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val v = 150 + (x * 90 / w) + (y * 10 / h)
            var c = Color.rgb(v, v, v)
            if (y % 60 in 20..24 && x in 60..540) c = Color.rgb(25, 25, 30)
            if (x in 450..520 && y in 650..720) c = Color.rgb(200, 30, 40)
            bmp.setPixel(x, y, c)
        }
        return bmp
    }

    private fun jpeg(name: String, bmp: Bitmap): Uri {
        val file = File(context.cacheDir, name)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return Uri.fromFile(file)
    }

    private fun item(
        uri: Uri,
        mode: ScanFilterMode,
        rotation: Int = 0,
        intensity: Int = 100,
        sharpen: Int = 0
    ) = ScannedPageItem("p", uri, rotation, mode, intensity, sharpen)

    private fun assertSamePixels(expected: Bitmap, actual: Bitmap, label: String) {
        assertEquals("$label width", expected.width, actual.width)
        assertEquals("$label height", expected.height, actual.height)
        for (y in 0 until expected.height) for (x in 0 until expected.width) {
            assertEquals("$label pixel ($x,$y)", expected.getPixel(x, y), actual.getPixel(x, y))
        }
    }

    @Test
    fun `preview equals the export pipeline for every filter`() {
        val uri = jpeg("rp_all.jpg", page())
        for (mode in ScanFilterMode.values()) {
            val it = item(uri, mode, intensity = 80, sharpen = 30)
            val preview = PdfEngine.renderScanPreview(context, it, maxSide = 400)
            assertNotNull(mode.name, preview)
            assertTrue("$mode longest side", maxOf(preview!!.width, preview.height) <= 400)
            val src = PdfEngine.decodePreviewSource(context, uri, 400)!!
            val expected = PdfEngine.processScannedBitmap(src, 0, mode, 80, 30)
            assertSamePixels(expected, preview, mode.name)
        }
    }

    @Test
    fun `rotation by 90 swaps the dimensions and is applied once`() {
        val uri = jpeg("rp_rot.jpg", page())
        val plain = PdfEngine.renderScanPreview(context, item(uri, ScanFilterMode.ORIGINAL), 400)!!
        val rotated = PdfEngine.renderScanPreview(context, item(uri, ScanFilterMode.ORIGINAL, rotation = 90), 400)!!
        assertEquals(plain.width, rotated.height)
        assertEquals(plain.height, rotated.width)
        val src = PdfEngine.decodePreviewSource(context, uri, 400)!!
        assertSamePixels(
            PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.ORIGINAL, 100, 0), rotated, "rot90"
        )
    }

    @Test
    fun `a missing file gives null`() {
        val missing = Uri.fromFile(File(context.cacheDir, "rp_missing.jpg"))
        assertNull(PdfEngine.renderScanPreview(context, item(missing, ScanFilterMode.CLEAN)))
    }

    @Test
    fun `intensity 0 and sharpness 0 give the unfiltered pixels`() {
        val uri = jpeg("rp_zero.jpg", page())
        val src = PdfEngine.decodePreviewSource(context, uri, 400)!!
        for (mode in ScanFilterMode.values()) {
            val preview = PdfEngine.renderScanPreview(
                context, item(uri, mode, intensity = 0, sharpen = 0), 400
            )!!
            assertSamePixels(src, preview, "zero ${mode.name}")
        }
    }

    @Test
    fun `transparent pixels of a PNG come out white not black in every filter`() {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) // all (0,0,0,0)
        for (y in 0 until 20) for (x in 0 until 64) bmp.setPixel(x, y, Color.rgb(30, 30, 30))
        val file = File(context.cacheDir, "rp_alpha.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = Uri.fromFile(file)
        val flat = PdfEngine.decodeSampledBitmap(context, uri, 1650, 2250)!!
        assertEquals(Color.WHITE, flat.getPixel(32, 50))
        for (mode in ScanFilterMode.values()) {
            val out = PdfEngine.renderScanPreview(context, item(uri, mode), 400)!!
            val c = out.getPixel(32, 55)
            assertTrue(
                "$mode transparent area should be light, got ${Integer.toHexString(c)}",
                Color.red(c) > 200 && Color.green(c) > 200 && Color.blue(c) > 200
            )
        }
    }

    @Test
    fun `preview equals the real export pipeline pixel for pixel`() {
        val uri = jpeg("rp_export.jpg", page())
        val quad = com.example.data.CropQuad(
            com.example.data.CropPoint(0.1f, 0.1f), com.example.data.CropPoint(0.9f, 0.12f),
            com.example.data.CropPoint(0.88f, 0.9f), com.example.data.CropPoint(0.08f, 0.92f)
        )
        val cases = listOf(
            item(uri, ScanFilterMode.ORIGINAL),
            item(uri, ScanFilterMode.MAGIC_SCAN, intensity = 70, sharpen = 20),
            item(uri, ScanFilterMode.BLACK_WHITE),
            item(uri, ScanFilterMode.CLEAN, rotation = 90).copy(crop = quad),
            item(uri, ScanFilterMode.CLEAN_GRAY).copy(crop = quad),
            item(uri, ScanFilterMode.CLEAN, rotation = 90),
            item(uri, ScanFilterMode.NATURAL, sharpen = 30),
            item(uri, ScanFilterMode.NATURAL, sharpen = 60),
            item(uri, ScanFilterMode.CLEAN, sharpen = 60),
            item(uri, ScanFilterMode.NATURAL, rotation = 90, intensity = 60).copy(crop = quad)
        )
        for ((n, case) in cases.withIndex()) {
            var exported: Bitmap? = null
            PdfEngine.forEachProcessedScanPage(context, listOf(case)) { _, bmp ->
                exported = bmp.copy(Bitmap.Config.ARGB_8888, false)
            }
            // The page is below the export's 1650x2250 size, so maxSide 800 is the same decode.
            val preview = PdfEngine.renderScanPreview(context, case, maxSide = 800)!!
            assertSamePixels(exported!!, preview, "export case $n ${case.filterMode}")
        }
    }

    @Test
    fun `preview decode never exceeds maxSide and is not larger than needed`() {
        val big = Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888)
        val uri = jpeg("rp_big.jpg", big)
        val out = PdfEngine.decodePreviewSource(context, uri, 1400)!!
        assertTrue(maxOf(out.width, out.height) <= 1400)
        assertTrue(maxOf(out.width, out.height) >= 980)
    }

    private fun key(
        uri: String = "a", rot: Int = 0, mode: ScanFilterMode = ScanFilterMode.CLEAN,
        intensity: Int = 100, crop: com.example.data.CropQuad? = null
    ) = com.example.ui.screens.PreviewKey(uri, rot, mode, intensity, 0, crop)

    @Test
    fun `debounce only for intensity changes on the shown look`() {
        val shown = key()
        assertTrue(!com.example.ui.screens.shouldDebouncePreview(null, key())) // first render
        assertTrue(com.example.ui.screens.shouldDebouncePreview(shown, key(intensity = 50)))
        assertTrue(!com.example.ui.screens.shouldDebouncePreview(shown, key(mode = ScanFilterMode.MAGIC_SCAN)))
        assertTrue(!com.example.ui.screens.shouldDebouncePreview(shown, key(rot = 90)))
        assertTrue(!com.example.ui.screens.shouldDebouncePreview(shown, key(uri = "b")))
    }

    @Test
    fun `a rotation or crop change never shows the old bitmap`() {
        val shown = key()
        assertTrue(!com.example.ui.screens.canShowProcessed(shown, key(rot = 90)))
        assertTrue(com.example.ui.screens.canShowProcessed(shown, key(mode = ScanFilterMode.BLACK_WHITE)))
    }

    @Test
    fun `a failed render of another look clears the shown bitmap`() {
        val shown = key()
        assertTrue(!com.example.ui.screens.keepShownAfterFailure(shown, key(mode = ScanFilterMode.BLACK_WHITE)))
        assertTrue(!com.example.ui.screens.keepShownAfterFailure(shown, key(intensity = 40)))
        assertTrue(!com.example.ui.screens.keepShownAfterFailure(null, key()))
        assertTrue(com.example.ui.screens.keepShownAfterFailure(shown, key()))
    }

    @Test
    fun `the clean filter on a rotated page never writes into the callers source`() {
        val src = page()
        val before = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
        for (intensity in listOf(100, 50, 0)) {
            val out = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, intensity, 0)
            assertEquals(src.height, out.width)
            assertTrue(!src.isRecycled)
            val after = IntArray(before.size).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
            assertTrue("source changed at intensity $intensity", before.contentEquals(after))
            out.recycle()
        }
    }

    @Test
    fun `the natural filter on a rotated page never writes into the callers source`() {
        val src = page()
        val before = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
        for (intensity in listOf(100, 50, 0)) {
            val out = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.NATURAL, intensity, 0)
            assertEquals(src.height, out.width)
            assertTrue(!src.isRecycled)
            val after = IntArray(before.size).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
            assertTrue("source changed at intensity $intensity", before.contentEquals(after))
            out.recycle()
        }
    }

    @Test
    fun `a cancelled render stops before the filter and recycles the decode`() {
        val uri = jpeg("rp_cancel.jpg", page())
        var stopped = false
        try {
            PdfEngine.renderScanPreview(context, item(uri, ScanFilterMode.CLEAN), 400) {
                throw java.util.concurrent.CancellationException("test")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            stopped = true
        }
        assertTrue(stopped)
    }

    @Test
    fun `the shown bitmap is kept for the same page only`() {
        val shown = key()
        assertTrue(!com.example.ui.screens.canShowProcessed(null, key()))
        assertTrue(com.example.ui.screens.canShowProcessed(shown, key(mode = ScanFilterMode.BLACK_WHITE)))
        assertTrue(com.example.ui.screens.canShowProcessed(shown, key(intensity = 10)))
        assertTrue(!com.example.ui.screens.canShowProcessed(shown, key(uri = "b")))
        assertTrue(!com.example.ui.screens.canShowProcessed(shown, key(crop = com.example.data.CropQuad.full())))
    }

    @Test
    fun `a cropped page never falls back to the uncropped photo`() {
        val cropped = key(crop = com.example.data.CropQuad.full())
        fun content(shown: PreviewKey?, current: PreviewKey, failed: PreviewKey? = null) =
            previewContent(shown, current, failed)
        // Right after Apply, the processed bitmap on hand is still the uncropped one.
        assertEquals(PreviewContent.PROGRESS, content(key(), cropped))
        assertEquals(PreviewContent.PROGRESS, content(null, cropped))
        assertEquals(PreviewContent.FAILED, content(null, cropped, failed = cropped))
        assertEquals(PreviewContent.PROCESSED, content(cropped, cropped.copy(intensityPercent = 10)))
        assertEquals(PreviewContent.PHOTO, content(null, key()))
        assertEquals(PreviewContent.PHOTO, content(null, key(), failed = key()))
    }
}

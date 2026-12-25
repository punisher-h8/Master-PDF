package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfEngineCropTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fallback = CropQuad.full()
    private val rightHalf = quad(0.5f, 0f, 1f, 0f, 1f, 1f, 0.5f, 1f)

    private fun quad(vararg v: Float) = CropQuad(
        CropPoint(v[0], v[1]), CropPoint(v[2], v[3]), CropPoint(v[4], v[5]), CropPoint(v[6], v[7])
    )

    private val badQuads = mapOf(
        "bow-tie" to quad(0.9f, 0.1f, 0.1f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f),
        "mirrored" to quad(0.9f, 0.1f, 0.1f, 0.1f, 0.1f, 0.9f, 0.9f, 0.9f),
        "concave" to quad(0.6f, 0.6f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f),
        "collinear" to quad(0.1f, 0.5f, 0.4f, 0.5f, 0.7f, 0.5f, 0.9f, 0.5f),
        "tiny" to quad(0.1f, 0.1f, 0.2f, 0.1f, 0.2f, 0.2f, 0.1f, 0.2f),
        "short edge" to quad(0.5f, 0f, 0.51f, 0f, 1f, 1f, 0f, 1f),
        "outside" to quad(-0.1f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
        "not a number" to quad(Float.NaN, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
    )

    private fun pattern(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h) { i -> Color.rgb((i % w) * 255 / w, (i / w) * 255 / h, (i * 7) % 256) }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    private fun pixels(b: Bitmap) =
        IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun assertSame(expected: Bitmap, actual: Bitmap, label: String = "") {
        assertEquals("$label width", expected.width, actual.width)
        assertEquals("$label height", expected.height, actual.height)
        assertTrue("$label pixels", pixels(expected).contentEquals(pixels(actual)))
    }

    private fun rotate90(b: Bitmap) =
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, true)

    /** The normalised corners of a rectangle rotated by [degrees] around the image centre. */
    private fun rotatedRect(w: Int, h: Int, rw: Float, rh: Float, degrees: Float): CropQuad {
        val l = (w - rw) / 2f
        val t = (h - rh) / 2f
        val p = floatArrayOf(l, t, l + rw, t, l + rw, t + rh, l, t + rh)
        Matrix().apply { setRotate(degrees, w / 2f, h / 2f) }.mapPoints(p)
        return quad(*FloatArray(8) { p[it] / if (it % 2 == 0) w else h })
    }

    private fun assertNear(expected: CropQuad, actual: CropQuad, tolerance: Float) {
        for ((e, a) in listOf(
            expected.topLeft to actual.topLeft, expected.topRight to actual.topRight,
            expected.bottomRight to actual.bottomRight, expected.bottomLeft to actual.bottomLeft
        )) {
            assertTrue("$e vs $a", abs(e.x - a.x) <= tolerance && abs(e.y - a.y) <= tolerance)
        }
    }

    /** Dark grey 300x400 with a bright rectangle covering 60 %, rotated by 8 degrees. */
    private fun pagePhoto(draw: (Canvas, Paint) -> Unit = { _, _ -> }): Bitmap {
        val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(60, 60, 60))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 230, 230) }
        canvas.save()
        canvas.rotate(8f, 150f, 200f)
        canvas.drawRect(37.5f, 40f, 262.5f, 360f, paint)
        canvas.restore()
        draw(canvas, paint)
        return bmp
    }

    // ---- CropQuad ----

    @Test
    fun `usable and unusable quads`() {
        assertTrue(CropQuad.full().isUsable())
        assertTrue(CropQuad.full().inset(0.03f).isUsable())
        assertTrue(quad(0.2f, 0.1f, 0.8f, 0.15f, 0.95f, 0.9f, 0.05f, 0.85f).isUsable())
        for ((name, q) in badQuads) assertFalse(name, q.isUsable())
    }

    @Test
    fun `inset moves every corner of the full quad inwards`() {
        assertNear(quad(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f), CropQuad.full().inset(0.1f), 1e-5f)
    }

    // ---- warpToQuad ----

    @Test
    fun `the right half comes out pixel for pixel`() {
        val src = pattern(400, 300)
        val out = PdfEngine.warpToQuad(src, rightHalf)
        assertSame(Bitmap.createBitmap(src, 200, 0, 200, 300), out)
    }

    @Test
    fun `a tilted rectangle is straightened`() {
        val src = Bitmap.createBitmap(500, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(src)
        canvas.drawColor(Color.BLACK)
        canvas.rotate(12f, 250f, 300f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val colours = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW) // tl, tr, br, bl
        val quarters = listOf(
            floatArrayOf(100f, 100f, 250f, 300f), floatArrayOf(250f, 100f, 400f, 300f),
            floatArrayOf(250f, 300f, 400f, 500f), floatArrayOf(100f, 300f, 250f, 500f)
        )
        quarters.forEachIndexed { i, r ->
            paint.color = colours[i]
            canvas.drawRect(r[0], r[1], r[2], r[3], paint)
        }
        val out = PdfEngine.warpToQuad(src, rotatedRect(500, 600, 300f, 400f, 12f))
        assertTrue("width ${out.width}", abs(out.width - 300) <= 1)
        assertTrue("height ${out.height}", abs(out.height - 400) <= 1)
        val m = 4
        val corners = listOf(
            out.getPixel(m, m), out.getPixel(out.width - 1 - m, m),
            out.getPixel(out.width - 1 - m, out.height - 1 - m), out.getPixel(m, out.height - 1 - m)
        )
        corners.forEachIndexed { i, c ->
            val e = colours[i]
            assertTrue(
                "corner $i ${Integer.toHexString(c)}",
                abs(Color.red(c) - Color.red(e)) <= 12 && abs(Color.green(c) - Color.green(e)) <= 12 &&
                    abs(Color.blue(c) - Color.blue(e)) <= 12
            )
        }
    }

    @Test
    fun `the longest output side never exceeds the longest source side`() {
        val diamond = quad(0.5f, 0f, 1f, 0.6f, 0.5f, 1f, 0f, 0.4f)
        val sliver = quad(0f, 0f, 0.2f, 0f, 1f, 1f, 0.8f, 1f)
        for (q in listOf(diamond, sliver)) {
            assertTrue(q.isUsable())
            val out = PdfEngine.warpToQuad(pattern(400, 400), q)
            assertTrue("${out.width}x${out.height}", maxOf(out.width, out.height) <= 400)
        }
    }

    @Test
    fun `the output never has more pixels than the source, and keeps its shape`() {
        val src = pattern(1000, 100)
        val diamond = quad(0.5f, 0f, 1f, 0.6f, 0.5f, 1f, 0f, 0.4f)
        val out = PdfEngine.warpToQuad(src, diamond)
        assertTrue("${out.width}x${out.height}", out.width * out.height <= 1000 * 100)
        assertTrue("not needlessly small", out.width * out.height > 95_000)
        // Edges in pixels: top (500, 60), left (500, 40).
        assertEquals(hypot(500f, 60f) / hypot(500f, 40f), out.width.toFloat() / out.height, 0.02f)
    }

    @Test
    fun `an unusable quad gives a copy of the source`() {
        val src = pattern(80, 60)
        for ((name, q) in badQuads) {
            val out = PdfEngine.warpToQuad(src, q)
            assertNotSame(name, src, out)
            assertSame(src, out, name)
        }
    }

    // ---- pipeline ----

    @Test
    fun `crop then rotation then filter, and intensity 0 gives the cropped and rotated original`() {
        val src = pattern(400, 300)
        val cropped = PdfEngine.warpToQuad(src, rightHalf)
        for (rotation in listOf(0, 90)) {
            val original = if (rotation == 90) rotate90(cropped) else cropped
            for (mode in ScanFilterMode.entries) {
                val zero = PdfEngine.processScannedBitmap(src, rotation, mode, 0, 0, rightHalf)
                assertEquals(if (rotation == 90) 300 else 200, zero.width)
                assertEquals(if (rotation == 90) 200 else 300, zero.height)
                assertSame(original, zero, "$mode $rotation intensity 0")
                val full = PdfEngine.processScannedBitmap(src, rotation, mode, 70, 20, rightHalf)
                assertSame(
                    PdfEngine.processScannedBitmap(cropped, rotation, mode, 70, 20), full, "$mode $rotation"
                )
            }
        }
        assertFalse("the caller's bitmap is untouched", src.isRecycled)
    }

    @Test
    fun `an unusable or missing crop changes nothing`() {
        val src = pattern(80, 60)
        val plain = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 80, 10)
        assertSame(plain, PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 80, 10, null))
        for ((name, q) in badQuads) {
            assertSame(plain, PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 80, 10, q), name)
        }
    }

    @Test
    fun `the source is released right after the warp when the caller asks for it`() {
        val src = pattern(80, 60)
        val out = PdfEngine.processScannedBitmap(
            src, 0, ScanFilterMode.ORIGINAL, 100, 0, rightHalf, recycleSourceWhenReplaced = true
        )
        assertTrue(src.isRecycled)
        assertFalse(out.isRecycled)
        assertEquals(40, out.width)
    }

    @Test
    fun `the export and the preview both apply the page's crop`() {
        val file = File(context.cacheDir, "crop_page.png")
        FileOutputStream(file).use { pattern(400, 300).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val item = ScannedPageItem(
            "p", Uri.fromFile(file), rotationDegrees = 90, filterMode = ScanFilterMode.CLEAN, crop = rightHalf
        )
        val expected = PdfEngine.processScannedBitmap(
            pattern(400, 300), 90, ScanFilterMode.CLEAN, 100, 0, rightHalf
        )
        assertSame(expected, PdfEngine.renderScanPreview(context, item)!!, "preview")
        var exported: Bitmap? = null
        assertEquals(1, PdfEngine.forEachProcessedScanPage(context, listOf(item)) { _, b ->
            exported = b.copy(Bitmap.Config.ARGB_8888, false)
        })
        assertSame(expected, exported!!, "export")
    }

    // ---- suggestQuad ----

    @Test
    fun `a tilted bright page is found`() {
        assertNear(rotatedRect(300, 400, 225f, 320f, 8f), PdfEngine.suggestQuad(pagePhoto()), 0.04f)
    }

    @Test
    fun `a page seen at an angle on a grey laptop with dark keys is found`() {
        val photo = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo)
        canvas.drawColor(Color.rgb(120, 122, 126))
        val key = Paint().apply { color = Color.rgb(35, 35, 38) }
        for (y in 0..11) for (x in 0..9) canvas.drawRect(x * 90f + 8, y * 100f + 8, x * 90f + 82, y * 100f + 92, key)
        val corners = floatArrayOf(190f, 170f, 720f, 140f, 800f, 1010f, 110f, 1040f)
        canvas.concat(Matrix().apply {
            setPolyToPoly(floatArrayOf(0f, 0f, 600f, 0f, 600f, 850f, 0f, 850f), 0, corners, 0, 4)
        })
        canvas.drawRect(0f, 0f, 600f, 850f, Paint().apply { color = Color.rgb(222, 220, 212) })
        val ink = Paint().apply { color = Color.rgb(40, 40, 60) }
        for (i in 0..14) canvas.drawRect(60f, 80f + i * 48, 540f, 92f + i * 48, ink)
        val expected = quad(*FloatArray(8) { corners[it] / if (it % 2 == 0) 900f else 1200f })
        assertNear(expected, PdfEngine.suggestQuad(photo), 0.02f)
    }

    @Test
    fun `the suggested crop leaves no strip of the dark table along any edge`() {
        for (degrees in listOf(6f, -6f, 0f, 2f)) {
            val photo = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(photo)
            canvas.drawColor(Color.rgb(40, 40, 40))
            canvas.rotate(degrees, 750f, 1000f)
            canvas.drawRect(200f, 250f, 1300f, 1750f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 230, 230) })
            val out = PdfEngine.warpToQuad(photo, PdfEngine.suggestQuad(photo))
            // The page is 1100 x 1500: only a thin margin may be lost.
            assertTrue("$degrees: ${out.width}x${out.height}", out.width >= 1060 && out.height >= 1460)
            fun light(x: Int, y: Int) = Color.luminance(out.getPixel(x, y)) >= Color.luminance(Color.rgb(100, 100, 100))
            for (i in 0..3) {
                val lines = mapOf(
                    "row $i" to (0 until out.width).map { light(it, i) },
                    "row -$i" to (0 until out.width).map { light(it, out.height - 1 - i) },
                    "column $i" to (0 until out.height).map { light(i, it) },
                    "column -$i" to (0 until out.height).map { light(out.width - 1 - i, it) }
                )
                for ((name, line) in lines) {
                    val share = line.count { it }.toFloat() / line.size
                    assertTrue("$degrees degrees, $name: $share light", share >= 0.98f)
                }
            }
        }
    }

    @Test
    fun `the page is picked over a smaller bright blob`() {
        val photo = pagePhoto { c, p -> c.drawRect(0f, 370f, 40f, 400f, p) }
        assertNear(rotatedRect(300, 400, 225f, 320f, 8f), PdfEngine.suggestQuad(photo), 0.04f)
    }

    @Test
    fun `a large photo is found at the same place`() {
        val big = Bitmap.createScaledBitmap(pagePhoto(), 1200, 1600, true)
        assertNear(rotatedRect(300, 400, 225f, 320f, 8f), PdfEngine.suggestQuad(big), 0.04f)
        assertFalse(big.isRecycled)
    }

    @Test
    fun `unsure images give the full page`() {
        for (level in listOf(0, 128, 255)) {
            val flat = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
            flat.eraseColor(Color.rgb(level, level, level))
            assertEquals(fallback, PdfEngine.suggestQuad(flat))
        }
        val threeBorders = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(threeBorders)
        canvas.drawColor(Color.rgb(60, 60, 60))
        canvas.drawRect(0f, 0f, 300f, 250f, Paint().apply { color = Color.rgb(230, 230, 230) })
        assertEquals(fallback, PdfEngine.suggestQuad(threeBorders))
    }

    /** A page that fills the photo, with a printed frame [margin] px from its edges. */
    private fun framedPage(margin: Float): Bitmap {
        val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(235, 235, 235))
        val frame = Paint().apply {
            color = Color.rgb(30, 30, 30)
            style = Paint.Style.STROKE
            strokeWidth = 12f
        }
        canvas.drawRect(margin, margin, 300f - margin, 400f - margin, frame)
        return bmp
    }

    @Test
    fun `the inside of a printed frame is not taken for the page`() {
        // Wide margin: the rejected outside is the larger area. Thin margin: it is the smaller.
        for (margin in listOf(70f, 20f)) {
            assertEquals("margin $margin", fallback, PdfEngine.suggestQuad(framedPage(margin)))
        }
    }

    @Test
    fun `a larger bright area on three borders gives the full page`() {
        val photo = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo)
        canvas.drawColor(Color.rgb(60, 60, 60))
        val bright = Paint().apply { color = Color.rgb(230, 230, 230) }
        canvas.drawRect(0f, 0f, 300f, 220f, bright)
        canvas.drawRect(40f, 250f, 260f, 385f, bright)
        assertEquals(fallback, PdfEngine.suggestQuad(photo))
    }

    @Test
    fun `the crop survives a rotation and a filter change`() {
        val item = ScannedPageItem("p", Uri.EMPTY, crop = rightHalf)
        assertEquals(rightHalf, item.copy(rotationDegrees = 90).copy(filterMode = ScanFilterMode.GRAYSCALE).crop)
    }

    @Test
    fun `tiny, extreme and recycled bitmaps never throw`() {
        for ((w, h) in listOf(1 to 1, 2 to 2, 1 to 2000, 2000 to 1)) {
            assertTrue(PdfEngine.suggestQuad(pattern(w, h)).isUsable())
        }
        assertEquals(fallback, PdfEngine.suggestQuad(pattern(20, 20).apply { recycle() }))
    }
}

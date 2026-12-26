package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.ScanFilterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineCleanDocumentTest {

    private fun lum(p: Int) = 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)

    private fun uniform(w: Int, h: Int, r: Int, g: Int = r, b: Int = r): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(r, g, b))
        return bmp
    }

    // Paper 240, illumination 1.0 (left) to 0.5 (right), black text bars, one blue stamp.
    private fun page(): Bitmap {
        val w = 400
        val h = 500
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val k = 1.0 - 0.5 * x / (w - 1)
            var r = 240
            var g = 240
            var b = 240
            val textBar = y in 100..103 && (x in 20..110 || x in 280..370)
            val stamp = y in 200..229 && (x in 60..89 || x in 300..329)
            if (textBar) { r = 30; g = 30; b = 30 }
            if (stamp) { r = 40; g = 60; b = 200 }
            bmp.setPixel(x, y, Color.rgb((r * k).toInt(), (g * k).toInt(), (b * k).toInt()))
        }
        return bmp
    }

    @Test
    fun `clean whitens paper under uneven light and keeps ink dark and the stamp blue`() {
        val src = page()
        val out = PdfEngine.applyCleanDocument(src, keepColor = true)
        assertNotSame(src, out)
        assertEquals(src.width, out.width)
        assertEquals(src.height, out.height)
        for (x in listOf(10, 390)) {
            assertTrue("paper x=$x lum ${lum(out.getPixel(x, 300))}", lum(out.getPixel(x, 300)) >= 245)
        }
        for (x in listOf(60, 330)) {
            assertTrue("text x=$x", lum(out.getPixel(x, 101)) <= 90)
        }
        for (x in listOf(75, 315)) {
            val p = out.getPixel(x, 215)
            assertTrue("stamp x=$x B-R=${Color.blue(p) - Color.red(p)}", Color.blue(p) - Color.red(p) >= 80)
        }
    }

    @Test
    fun `clean keeps distinct coloured marks distinguishable under uneven illumination`() {
        val src = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        for (y in 0 until src.height) for (x in 0 until src.width) {
            val light = 1f - 0.45f * x / (src.width - 1)
            val paper = (245f * light).toInt().coerceIn(0, 255)
            val mark = when (x) {
                in 20..59 -> Color.rgb(210, 35, 35)
                in 90..129 -> Color.rgb(30, 150, 45)
                in 160..199 -> Color.rgb(35, 65, 210)
                else -> Color.rgb(paper, paper, paper)
            }
            val p = if (x in 20..59 || x in 90..129 || x in 160..199) {
                Color.rgb(
                    (Color.red(mark) * light).toInt(),
                    (Color.green(mark) * light).toInt(),
                    (Color.blue(mark) * light).toInt()
                )
            } else mark
            src.setPixel(x, y, p)
        }

        val out = PdfEngine.applyCleanDocument(src, keepColor = true)
        val samples = listOf(40, 110, 180).map { x -> out.getPixel(x, 60) }
        assertTrue("red mark remains red: ${Integer.toHexString(samples[0])}",
            Color.red(samples[0]) > Color.green(samples[0]) * 2 &&
                Color.red(samples[0]) > Color.blue(samples[0]) * 2)
        assertTrue("green mark remains green: ${Integer.toHexString(samples[1])}",
            Color.green(samples[1]) > Color.red(samples[1]) * 2 &&
                Color.green(samples[1]) > Color.blue(samples[1]) * 1.5)
        assertTrue("blue mark remains blue: ${Integer.toHexString(samples[2])}",
            Color.blue(samples[2]) > Color.red(samples[2]) * 2 &&
                Color.blue(samples[2]) > Color.green(samples[2]) * 1.5)
        assertTrue("the source is unchanged", !src.isRecycled)
    }

    @Test
    fun `clean gray drops the stamp colour`() {
        val out = PdfEngine.applyCleanDocument(page(), keepColor = false)
        for (x in listOf(75, 315)) {
            val p = out.getPixel(x, 215)
            assertTrue("R=${Color.red(p)} B=${Color.blue(p)}", Math.abs(Color.red(p) - Color.blue(p)) <= 3)
        }
    }

    @Test
    fun `an all white page stays white`() {
        val out = PdfEngine.applyCleanDocument(uniform(64, 64, 255), true)
        assertTrue(lum(out.getPixel(32, 32)) >= 250)
    }

    @Test
    fun `an all black page stays black`() {
        val out = PdfEngine.applyCleanDocument(uniform(64, 64, 0), true)
        assertTrue(lum(out.getPixel(32, 32)) <= 15)
    }

    @Test
    fun `a uniform grey page is shadowed paper and becomes white`() {
        val out = PdfEngine.applyCleanDocument(uniform(64, 64, 128), true)
        assertTrue(lum(out.getPixel(32, 32)) >= 235)
    }

    @Test
    fun `a dark photo is not blown out`() {
        val rnd = Random(7)
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        for (y in 0 until 120) for (x in 0 until 120) {
            bmp.setPixel(x, y, Color.rgb(rnd.nextInt(20, 91), rnd.nextInt(20, 91), rnd.nextInt(20, 91)))
        }
        val out = PdfEngine.applyCleanDocument(bmp, true)
        var sum = 0.0
        var white = 0
        for (y in 0 until 120) for (x in 0 until 120) {
            val l = lum(out.getPixel(x, y))
            sum += l
            if (l > 230) white++
        }
        assertTrue("mean ${sum / 14400}", sum / 14400 <= 120)
        assertTrue("white share $white", white < 14400 / 2)
    }

    @Test
    fun `tiny bitmaps do not throw`() {
        assertEquals(1, PdfEngine.applyCleanDocument(uniform(1, 1, 200), true).width)
        assertEquals(3, PdfEngine.applyCleanDocument(uniform(3, 3, 200), false).height)
    }

    @Test
    fun `processScannedBitmap at intensity 0 returns the input pixels`() {
        val src = page()
        val out = PdfEngine.processScannedBitmap(src, 0, ScanFilterMode.CLEAN, 0, 0)
        for ((x, y) in listOf(10 to 10, 75 to 215, 390 to 300, 60 to 101)) {
            val a = src.getPixel(x, y)
            val b = out.getPixel(x, y)
            assertTrue(Math.abs(Color.red(a) - Color.red(b)) <= 2)
            assertTrue(Math.abs(Color.green(a) - Color.green(b)) <= 2)
            assertTrue(Math.abs(Color.blue(a) - Color.blue(b)) <= 2)
        }
    }

    @Test
    fun `processScannedBitmap at intensity 100 equals the filter plus rotation and keeps the caller bitmap`() {
        val src = page()
        val out = PdfEngine.processScannedBitmap(src, 0, ScanFilterMode.CLEAN, 100, 0)
        val direct = PdfEngine.applyCleanDocument(src, true)
        for ((x, y) in listOf(10 to 10, 75 to 215, 390 to 300, 60 to 101)) {
            assertEquals(direct.getPixel(x, y), out.getPixel(x, y))
        }
        assertTrue("the caller's bitmap must stay usable", !src.isRecycled)
        val gray = PdfEngine.processScannedBitmap(src, 0, ScanFilterMode.CLEAN_GRAY, 100, 0)
        val p = gray.getPixel(75, 215)
        assertTrue(Math.abs(Color.red(p) - Color.blue(p)) <= 3)
    }

    @Test
    fun `clean with rotation 90 swaps the dimensions`() {
        val src = page()
        val out = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 100, 0)
        assertEquals(src.height, out.width)
        assertEquals(src.width, out.height)
    }

    @Test
    fun `the dark page treatment ramps smoothly instead of a cliff`() {
        // Uniform pages whose paper estimate (95th percentile) is 89 and 91.
        fun meanLum(v: Int): Double {
            val out = PdfEngine.applyCleanDocument(uniform(64, 64, v), true)
            return lum(out.getPixel(32, 32))
        }
        val diff = Math.abs(meanLum(89) - meanLum(91))
        assertTrue("diff $diff", diff <= 12) // the old cliff gave about 83
        // Monotonic: a lighter paper never gives a darker result across the ramp.
        var previous = -1.0
        for (v in 70..110 step 4) {
            val l = meanLum(v)
            assertTrue("p95 $v gave $l after $previous", l >= previous - 1.0)
            previous = l
        }
    }

    @Test
    fun `a big solid black block stays black and the paper around it stays white`() {
        // The closing (dilate then erode, radius 5 on the 1/8 grid = 40 px) keeps a block
        // larger than its window dark, and a black pixel stays black whatever the estimate is.
        val bmp = uniform(600, 600, 255)
        for (y in 225 until 375) for (x in 225 until 375) bmp.setPixel(x, y, Color.BLACK)
        val out = PdfEngine.applyCleanDocument(bmp, true)
        assertTrue(lum(out.getPixel(300, 300)) <= 60)
        assertTrue(lum(out.getPixel(150, 300)) >= 245)
        assertTrue(lum(out.getPixel(300, 450)) >= 245)
    }

    @Test
    fun `rotated with intensity 50 gives the swapped size and a blended pixel`() {
        val src = page()
        val full = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 100, 0)
        val half = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 50, 0)
        assertEquals(src.height, half.width)
        assertEquals(src.width, half.height)
        assertTrue(!src.isRecycled)
        // intensity 0 is the rotated original; the 50 % result is the middle of original and full.
        val none = PdfEngine.processScannedBitmap(src, 90, ScanFilterMode.CLEAN, 0, 0)
        for ((px, py) in listOf(10 to 10, 100 to 200, 400 to 350)) {
            val o = none.getPixel(px, py)
            val f = full.getPixel(px, py)
            val h = half.getPixel(px, py)
            for (shift in listOf(16, 8, 0)) {
                val expected = (((o shr shift) and 255) + ((f shr shift) and 255)) / 2.0
                assertEquals(expected, ((h shr shift) and 255).toDouble(), 2.0)
            }
        }
    }

    @Test
    fun `a clean pass leaves the callers bitmap untouched`() {
        val src = page()
        val before = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
        for (rot in listOf(0, 90)) for (pct in listOf(0, 50, 100)) {
            PdfEngine.processScannedBitmap(src, rot, ScanFilterMode.CLEAN, pct, 0)
        }
        val after = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
        assertTrue(before.contentEquals(after))
        assertTrue(!src.isRecycled)
    }

    @Test
    fun `timing of a 12 megapixel page (informational)`() {
        org.junit.Assume.assumeTrue(Runtime.getRuntime().maxMemory() >= 512L * 1024 * 1024)
        val bmp = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(230, 230, 225))
        val t0 = System.nanoTime()
        val out = PdfEngine.processScannedBitmap(bmp, 0, ScanFilterMode.CLEAN, 100, 0)
        println("CLEAN 12MP: ${(System.nanoTime() - t0) / 1_000_000} ms")
        assertEquals(4000, out.width)
    }
}

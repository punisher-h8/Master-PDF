package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineCleanGridTest {

    // The owner's sample size: 460x644, where the grid cell is exactly 8 px (the old 1/8).
    private fun samplePage(): Bitmap {
        val w = 460
        val h = 644
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val k = 1.0 - 0.4 * x / (w - 1) - 0.1 * y / (h - 1)
            var r = 236
            var g = 234
            var b = 228
            if (y in 100..103 && x in 30..200) { r = 35; g = 35; b = 40 }
            if (y in 300..339 && x in 60..99) { r = 40; g = 60; b = 200 }
            if (y in 450..549 && x in 250..349) { r = 70; g = 70; b = 75 }
            bmp.setPixel(x, y, Color.rgb((r * k).toInt(), (g * k).toInt(), (b * k).toInt()))
        }
        return bmp
    }

    @Test
    fun `the 460x644 sample keeps the result of the old 1 over 8 grid`() {
        // Values recorded from the previous implementation (cell 8 px). The 100x100 dark block
        // is about as wide as the window, so its centre stays partly dark (0x404253).
        val out = PdfEngine.applyCleanDocument(samplePage(), true)
        val expected = mapOf(
            (10 to 10) to 0xffffffff.toInt(),
            (440 to 600) to 0xffffffff.toInt(),
            (100 to 101) to 0xff000000.toInt(),
            (80 to 320) to 0xff0000ff.toInt(),
            (300 to 500) to 0xff404253.toInt(),
            (250 to 460) to 0xff000000.toInt(),
            (200 to 200) to 0xffffffff.toInt()
        )
        for ((pt, want) in expected) {
            val got = out.getPixel(pt.first, pt.second)
            for (shift in listOf(16, 8, 0)) {
                assertEquals("$pt shift $shift", (want shr shift) and 255, (got shr shift) and 255)
            }
        }
    }

    // An A4 page (210x297 mm) with a solid dark and a solid blue 15 mm square, at any size.
    private fun a4(longSide: Int): Bitmap {
        val h = longSide
        val w = longSide * 210 / 297
        val pxPerMm = longSide / 297.0
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(235, 235, 230))
        val side = (15 * pxPerMm).toInt()
        fun fill(x0: Int, y0: Int, c: Int) {
            for (y in y0 until y0 + side) for (x in x0 until x0 + side) bmp.setPixel(x, y, c)
        }
        fill((40 * pxPerMm).toInt(), (60 * pxPerMm).toInt(), Color.rgb(70, 70, 75))
        fill((120 * pxPerMm).toInt(), (60 * pxPerMm).toInt(), Color.rgb(60, 80, 170))
        return bmp
    }

    @Test
    fun `a 15 mm block gives the same result at 700 px and at 3600 px`() {
        // 80 cells over 297 mm = 3.7 mm a cell, so the 11 cell window (41 mm) is wider than a
        // 15 mm block: the block is treated as ink and KEPT (dark stays dark, blue stays blue)
        // at both sizes, instead of being erased only in the big export.
        val results = listOf(700, 3600).map { size ->
            val out = PdfEngine.applyCleanDocument(a4(size), true)
            val mm = size / 297.0
            val dark = out.getPixel(((40 + 7.5) * mm).toInt(), ((60 + 7.5) * mm).toInt())
            val blue = out.getPixel(((120 + 7.5) * mm).toInt(), ((60 + 7.5) * mm).toInt())
            dark to blue
        }
        for ((dark, blue) in results) {
            assertTrue("dark ${Integer.toHexString(dark)}", Color.red(dark) <= 60 && Color.green(dark) <= 60 && Color.blue(dark) <= 70)
            assertTrue("blue ${Integer.toHexString(blue)}", Color.blue(blue) - Color.red(blue) >= 150 && Color.red(blue) <= 60)
        }
        for (shift in listOf(16, 8, 0)) {
            assertEquals(((results[0].first shr shift) and 255).toDouble(), ((results[1].first shr shift) and 255).toDouble(), 20.0)
            assertEquals(((results[0].second shr shift) and 255).toDouble(), ((results[1].second shr shift) and 255).toDouble(), 20.0)
        }
    }

    @Test
    fun `the source is freed after a rotation only when the caller allows it`() {
        for (mode in com.example.data.ScanFilterMode.entries) for (pct in listOf(50, 100)) {
            // Robolectric's rotated bitmaps cannot be read, which the old filters' blend needs.
            val clean = mode == com.example.data.ScanFilterMode.CLEAN || mode == com.example.data.ScanFilterMode.CLEAN_GRAY ||
                mode == com.example.data.ScanFilterMode.NATURAL
            if (pct < 100 && !clean) continue
            val keep = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.GRAY) }
            val out = PdfEngine.processScannedBitmap(keep, 90, mode, pct, 0)
            assertTrue("$mode $pct kept", !keep.isRecycled)
            assertEquals(60, out.width)

            val free = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.GRAY) }
            val out2 = PdfEngine.processScannedBitmap(free, 90, mode, pct, 0, recycleSourceWhenReplaced = true)
            assertTrue("$mode $pct freed", free.isRecycled)
            assertTrue(!out2.isRecycled)
            assertEquals(60, out2.width)
        }
    }
}

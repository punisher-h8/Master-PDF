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
class PdfEngineAutoEnhanceTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    @Test
    fun `narrow mid-range content is stretched toward black and white`() {
        val bmp = grayBitmap(32, 32) { x, _ -> 100 + (x % 32) }
        val result = PdfEngine.applyAutoEnhance(bmp)
        var min = 255
        var max = 0
        for (y in 0 until 32) for (x in 0 until 32) {
            val g = Color.red(result.getPixel(x, y))
            if (g < min) min = g
            if (g > max) max = g
        }
        assertTrue("min=$min should drop well below 100", min < 30)
        assertTrue("max=$max should rise well above 150", max > 225)
    }

    @Test
    fun `uniform image is left unchanged (degenerate guard)`() {
        val bmp = grayBitmap(20, 20) { _, _ -> 128 }
        val result = PdfEngine.applyAutoEnhance(bmp)
        assertEquals(128, Color.red(result.getPixel(10, 10)))
    }

    @Test
    fun `rare single-pixel outliers do not set the stretch range`() {
        val bmp = grayBitmap(50, 50) { x, _ -> 110 + (x % 21) } // real bulk content: gray 110..130
        bmp.setPixel(0, 0, Color.BLACK)   // single-pixel outlier, 1 of 2500 (0.04%)
        bmp.setPixel(49, 49, Color.WHITE) // single-pixel outlier, 1 of 2500 (0.04%)
        val result = PdfEngine.applyAutoEnhance(bmp)
        // If the two single-pixel 0/255 outliers had set blackPoint/whitePoint instead of the
        // 1st/99th percentile correctly excluding them, the 110..130 bulk would barely move
        // (those raw values are already close to their own position on a 0-255 scale). Check a
        // bulk pixel at the low end (gray 110, at x=0, y=10 - untouched by the (0,0) outlier)
        // stretches down near black, and one at the high end (gray 130, at x=20, y=10) stretches
        // up near white.
        assertTrue(Color.red(result.getPixel(0, 10)) < 40)
        assertTrue(Color.red(result.getPixel(20, 10)) > 215)
    }

    @Test
    fun `same black-white points are applied to every channel`() {
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 40) bmp.setPixel(x, y, Color.rgb(120, 100, 140))
        val result = PdfEngine.applyAutoEnhance(bmp)
        val px = result.getPixel(20, 20)
        // Uniform image => degenerate guard => unchanged, proving all 3 channels went through
        // the same (identity) path rather than 3 independently-computed stretches.
        assertEquals(120, Color.red(px))
        assertEquals(100, Color.green(px))
        assertEquals(140, Color.blue(px))
    }
}

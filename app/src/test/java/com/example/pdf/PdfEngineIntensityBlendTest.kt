package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineIntensityBlendTest {

    private fun solid(gray: Int): Bitmap {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        for (y in 0 until 4) for (x in 0 until 4) bmp.setPixel(x, y, Color.rgb(gray, gray, gray))
        return bmp
    }

    @Test
    fun `100 percent intensity returns the filtered bitmap unchanged`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 100)
        assertEquals(200, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `0 percent intensity returns the original bitmap unchanged`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 0)
        assertEquals(100, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `50 percent intensity averages original and filtered`() {
        val original = solid(100)
        val filtered = solid(200)
        val result = PdfEngine.blendTowardOriginal(original, filtered, 50)
        assertEquals(150, Color.red(result.getPixel(0, 0)))
    }

    @Test
    fun `out-of-range percent is clamped defensively`() {
        val original = solid(100)
        val filtered = solid(200)
        assertEquals(200, Color.red(PdfEngine.blendTowardOriginal(original, filtered, 150).getPixel(0, 0)))
        assertEquals(100, Color.red(PdfEngine.blendTowardOriginal(original, filtered, -30).getPixel(0, 0)))
    }
}

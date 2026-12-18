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
class PdfEngineAdaptiveThresholdTest {

    private fun solidBitmap(width: Int, height: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height) { color }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    @Test
    fun `uniform white bitmap stays fully white, no crash`() {
        val input = solidBitmap(20, 20, Color.WHITE)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.WHITE, output.getPixel(10, 10))
        assertEquals(Color.WHITE, output.getPixel(0, 0))
        assertEquals(Color.WHITE, output.getPixel(19, 19))
    }

    @Test
    fun `uniform black bitmap stays fully black, no crash`() {
        val input = solidBitmap(20, 20, Color.BLACK)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.BLACK, output.getPixel(10, 10))
        assertEquals(Color.BLACK, output.getPixel(0, 0))
    }

    @Test
    fun `dark text region on a light page becomes black while the page stays white`() {
        val input = solidBitmap(20, 20, Color.WHITE)
        // A 4x4 dark "ink" patch well inside the window radius.
        val darkPixels = IntArray(4 * 4) { Color.rgb(20, 20, 20) }
        input.setPixels(darkPixels, 0, 4, 8, 8, 4, 4)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(Color.BLACK, output.getPixel(9, 9))
        assertEquals(Color.WHITE, output.getPixel(1, 1))
    }

    @Test
    fun `output preserves source dimensions`() {
        val input = solidBitmap(15, 9, Color.WHITE)
        val output = PdfEngine.applyAdaptiveBlackWhiteThreshold(input, windowRadiusPx = 3, bias = 12)
        assertEquals(15, output.width)
        assertEquals(9, output.height)
    }
}

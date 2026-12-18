package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineShadowRemovalTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    @Test
    fun `left-to-right shadow gradient is flattened`() {
        val bmp = grayBitmap(64, 64) { x, _ -> 80 + ((200 - 80) * x / 63) }
        val result = PdfEngine.applyShadowRemoval(bmp)
        val leftAvg = (0 until 8).sumOf { x -> (0 until 64).sumOf { y -> Color.red(result.getPixel(x, y)) } } / (8 * 64)
        val rightAvg = (56 until 64).sumOf { x -> (0 until 64).sumOf { y -> Color.red(result.getPixel(x, y)) } } / (8 * 64)
        assertTrue("left=$leftAvg right=$rightAvg should be close after correction", abs(leftAvg - rightAvg) < 15)
    }

    @Test
    fun `dark patch stays darker than its corrected background`() {
        val bmp = grayBitmap(64, 64) { _, _ -> 140 }
        for (y in 28 until 32) for (x in 28 until 32) bmp.setPixel(x, y, Color.BLACK)
        val result = PdfEngine.applyShadowRemoval(bmp)
        val patchGray = Color.red(result.getPixel(30, 30))
        val backgroundGray = Color.red(result.getPixel(5, 5))
        assertTrue("patch=$patchGray should stay well below background=$backgroundGray", patchGray < backgroundGray - 80)
    }

    @Test
    fun `uniform page is flat-fielded to near white`() {
        val bmp = grayBitmap(40, 40) { _, _ -> 120 }
        val result = PdfEngine.applyShadowRemoval(bmp)
        assertTrue(Color.red(result.getPixel(20, 20)) > 240)
    }

    @Test
    fun `tiny bitmap does not crash`() {
        val bmp = grayBitmap(6, 6) { x, y -> (x + y) * 10 }
        val result = PdfEngine.applyShadowRemoval(bmp)
        assertEquals(6, result.width)
        assertEquals(6, result.height)
    }
}

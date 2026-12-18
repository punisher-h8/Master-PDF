package com.example.pdf

import android.graphics.ColorMatrix
import com.example.data.ScanFilterMode
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineLivePreviewTest {

    @Test
    fun `new filter modes resolve to a color matrix without throwing`() {
        PdfEngine.scanFilterColorMatrix(ScanFilterMode.SHADOW_REMOVAL)
        PdfEngine.scanFilterColorMatrix(ScanFilterMode.AUTO_ENHANCE)
    }

    @Test
    fun `100 percent intensity lerp returns the matrix unchanged`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val lerped = PdfEngine.lerpColorMatrix(matrix, 100)
        assertArrayEquals(matrix.array, lerped.array, 0.001f)
    }

    @Test
    fun `0 percent intensity lerp returns the identity matrix`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val lerped = PdfEngine.lerpColorMatrix(matrix, 0)
        assertArrayEquals(ColorMatrix().array, lerped.array, 0.001f)
    }

    @Test
    fun `50 percent intensity lerp is the midpoint of each coefficient`() {
        val matrix = PdfEngine.scanFilterColorMatrix(ScanFilterMode.MAGIC_SCAN)
        val identity = ColorMatrix().array
        val lerped = PdfEngine.lerpColorMatrix(matrix, 50)
        for (i in 0 until 20) {
            val expected = (matrix.array[i] + identity[i]) / 2f
            org.junit.Assert.assertEquals(expected, lerped.array[i], 0.01f)
        }
    }
}

package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.example.data.ScanFilterMode
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * End-to-end coverage proving SHADOW_REMOVAL and AUTO_ENHANCE run their real per-pixel algorithm
 * (applyShadowRemoval / applyAutoEnhance) through the full [PdfEngine.processScannedBitmap]
 * export pipeline, rather than only applying the rough live-preview [PdfEngine.scanFilterColorMatrix]
 * tint -- the gap a final whole-branch review found between [PdfEngine.applyShadowRemoval]
 * /[PdfEngine.applyAutoEnhance] (each already unit-tested on its own) and
 * [PdfEngine.processScannedBitmap] (which previously never called either).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineFilterPipelineTest {

    private fun grayBitmap(width: Int, height: Int, grayAt: (x: Int, y: Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) {
            val g = grayAt(x, y)
            bmp.setPixel(x, y, Color.rgb(g, g, g))
        }
        return bmp
    }

    /**
     * Reproduces the pre-fix export behavior: render [bitmap] through a white-backed canvas with
     * only the live-preview [ColorMatrixColorFilter] tint applied, never the real per-pixel
     * algorithm. Used as the "ColorMatrix-only render" baseline the review asked the new tests to
     * differ from.
     */
    private fun tintOnlyRender(bitmap: Bitmap, mode: ScanFilterMode): Bitmap {
        val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(PdfEngine.scanFilterColorMatrix(mode))
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return output
    }

    @Test
    fun `SHADOW_REMOVAL export flattens a shadow gradient instead of only tinting it`() {
        val bmp = grayBitmap(64, 64) { x, _ -> 80 + ((200 - 80) * x / 63) }

        val processed = PdfEngine.processScannedBitmap(bmp, 0, ScanFilterMode.SHADOW_REMOVAL, 100, 0)
        val tintOnly = tintOnlyRender(bmp, ScanFilterMode.SHADOW_REMOVAL)

        // The two renders must not be the same output: if processScannedBitmap regressed back to
        // only applying the preview tint, this would fail.
        assertNotEquals(Color.red(tintOnly.getPixel(5, 32)), Color.red(processed.getPixel(5, 32)))

        fun bandAverage(bitmap: Bitmap, xRange: IntRange) =
            xRange.sumOf { x -> (0 until 64).sumOf { y -> Color.red(bitmap.getPixel(x, y)) } } / (xRange.count() * 64)

        val processedLeft = bandAverage(processed, 0..7)
        val processedRight = bandAverage(processed, 56..63)
        assertTrue(
            "real flat-field correction should flatten the gradient: left=$processedLeft right=$processedRight",
            abs(processedLeft - processedRight) < 15
        )

        val tintLeft = bandAverage(tintOnly, 0..7)
        val tintRight = bandAverage(tintOnly, 56..63)
        assertTrue(
            "a tint-only render leaves most of the original gradient intact: left=$tintLeft right=$tintRight",
            abs(tintLeft - tintRight) > 80
        )
    }

    @Test
    fun `AUTO_ENHANCE export stretches contrast instead of only tinting it`() {
        val bmp = grayBitmap(32, 32) { x, _ -> 100 + (x % 32) } // narrow range: 100..131

        val processed = PdfEngine.processScannedBitmap(bmp, 0, ScanFilterMode.AUTO_ENHANCE, 100, 0)
        val tintOnly = tintOnlyRender(bmp, ScanFilterMode.AUTO_ENHANCE)

        assertNotEquals(Color.red(tintOnly.getPixel(16, 16)), Color.red(processed.getPixel(16, 16)))

        fun spread(bitmap: Bitmap): Pair<Int, Int> {
            var min = 255
            var max = 0
            for (y in 0 until 32) for (x in 0 until 32) {
                val g = Color.red(bitmap.getPixel(x, y))
                if (g < min) min = g
                if (g > max) max = g
            }
            return min to max
        }

        val (processedMin, processedMax) = spread(processed)
        assertTrue("real percentile-stretch should drop the black point well below 30: min=$processedMin", processedMin < 30)
        assertTrue("real percentile-stretch should raise the white point well above 225: max=$processedMax", processedMax > 225)

        val (tintMin, tintMax) = spread(tintOnly)
        assertTrue(
            "a tint-only render should not achieve anywhere near the full-range stretch: " +
                "tintMin=$tintMin tintMax=$tintMax vs processedMin=$processedMin processedMax=$processedMax",
            (tintMax - tintMin) < (processedMax - processedMin) / 2
        )
    }
}

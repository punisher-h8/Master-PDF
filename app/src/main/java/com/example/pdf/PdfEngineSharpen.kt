package com.example.pdf

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * Text-aware sharpening (the user's "text clarity" slider; runs after the filter).
 *
 * Luminance L = 0.299 R + 0.587 G + 0.114 B. Lb is L blurred by two 3x3 boxes (two 5x5 boxes when
 * the longest side is above 2500 px). The detail d = L - Lb is added back only where an edge is:
 * the mask is smoothstep(6, 24) of the Sobel gradient of Lb (per-pixel slope, Sobel / 8), widened
 * by a 3x3 max and smoothed by a 3x3 box. L2 = L + amount * mask * d is clamped to the 3x3
 * neighbourhood [min, max] of the ORIGINAL luminance, so there is no overshoot and no halo; the
 * same (rounded) offset is added to R, G and B, so the chroma is unchanged. A small capped
 * overshoot scaled by the slider is allowed beyond that range (k = min(8, 5 % of the range) * p),
 * so a crisp 1-2 px text edge still gains contrast; where the mask is 0 nothing changes.
 *
 * It works in horizontal bands in place: the original rows needed above the band (the "tail")
 * are saved before the band is overwritten, so no full-size float array and no extra bitmap.
 */

private const val SHARPEN_AMOUNT_AT_100 = 1.6f
private const val SHARPEN_GRADIENT_LOW = 6f
private const val SHARPEN_GRADIENT_HIGH = 24f
private const val SHARPEN_LARGE_SIDE_PX = 2500
private const val SHARPEN_BAND_ROWS = 64

/**
 * Sharpens [bitmap] in place and returns it (the same object). 0 returns it untouched. A bitmap
 * that is not mutable is sharpened as a copy (the copy is returned). The caller owns the bitmap.
 */
internal fun PdfEngine.applySmartSharpen(bitmap: Bitmap, sharpenPercent: Int): Bitmap =
    applySmartSharpenBanded(bitmap, sharpenPercent, SHARPEN_BAND_ROWS)

/** Same as [applySmartSharpen] with an explicit band height (tests pin that it does not matter). */
internal fun PdfEngine.applySmartSharpenBanded(bitmap: Bitmap, sharpenPercent: Int, bandRows: Int): Bitmap {
    val percent = sharpenPercent.coerceIn(0, 100)
    if (percent == 0) return bitmap
    val target = if (bitmap.isMutable) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, true)
    sharpenBitmapInPlace(target, percent / 100f, bandRows)
    return target
}

private fun sharpenBitmapInPlace(bmp: Bitmap, fraction: Float, requestedBand: Int) {
    val amount = fraction * SHARPEN_AMOUNT_AT_100
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return
    val half = if (max(w, h) > SHARPEN_LARGE_SIDE_PX) 2 else 1 // box half-width, applied twice
    val halo = 2 * half + 3 // blur 2*half, Sobel 1, max 1, box 1 (the final clamp needs 1 of them)
    val band = max(requestedBand, halo)

    val maxRows = min(h, band) + 2 * halo
    val buf = IntArray(maxRows * w)
    val lum = FloatArray(maxRows * w)
    val tmp = FloatArray(maxRows * w)
    val c = FloatArray(maxRows * w)
    val d = FloatArray(maxRows * w)
    val detail = FloatArray(maxRows * w)
    val out = IntArray(w)
    var tail: IntArray? = null // original rows y0-halo until y0

    var y0 = 0
    while (y0 < h) {
        val y1 = min(y0 + band, h)
        val rows = y1 - y0 + 2 * halo // buffer row j holds image row y0 - halo + j (clamped)
        for (j in 0 until rows) {
            val iy = y0 - halo + j
            when {
                iy < 0 -> bmp.getPixels(buf, j * w, w, 0, 0, w, 1) // row 0 is still original
                iy < y0 -> System.arraycopy(tail!!, (iy - (y0 - halo)) * w, buf, j * w, w)
                else -> bmp.getPixels(buf, j * w, w, 0, min(iy, h - 1), w, 1)
            }
        }
        if (y1 < h) {
            val nextTail = IntArray(halo * w)
            for (k in 0 until halo) {
                System.arraycopy(buf, ((y1 - halo + k) - (y0 - halo)) * w, nextTail, k * w, w)
            }
            tail = nextTail
        }

        for (i in 0 until rows * w) {
            val p = buf[i]
            lum[i] = 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)
        }
        boxBlur(lum, c, tmp, w, rows, half)
        boxBlur(c, d, tmp, w, rows, half) // d = Lb
        for (i in 0 until rows * w) detail[i] = lum[i] - d[i]
        sobelMask(d, c, w, rows) // c = mask 0..1
        maxFilter3(c, d, tmp, w, rows) // d = widened mask
        boxBlur(d, c, tmp, w, rows, 1) // c = final mask

        for (y in y0 until y1) {
            val jc = y - y0 + halo
            val base = jc * w
            var rowChanged = false
            for (x in 0 until w) {
                val i = base + x
                val p = buf[i]
                val m = c[i]
                if (m <= 0f) {
                    out[x] = p
                    continue
                }
                var lo = Float.MAX_VALUE
                var hi = -Float.MAX_VALUE
                for (dy in -1..1) {
                    val rb = (jc + dy) * w
                    for (dx in -1..1) {
                        val v = lum[rb + (x + dx).coerceIn(0, w - 1)]
                        if (v < lo) lo = v
                        if (v > hi) hi = v
                    }
                }
                val l = lum[i]
                val k = sharpenOvershoot(lo, hi, fraction)
                val l2 = (l + amount * m * detail[i]).coerceIn(lo - k, hi + k)
                val delta = Math.floor((l2 - l + 0.5f).toDouble()).toInt()
                if (delta == 0) {
                    out[x] = p
                } else {
                    rowChanged = true
                    val r = (((p shr 16) and 255) + delta).coerceIn(0, 255)
                    val g = (((p shr 8) and 255) + delta).coerceIn(0, 255)
                    val b = ((p and 255) + delta).coerceIn(0, 255)
                    out[x] = (p and (255 shl 24)) or (r shl 16) or (g shl 8) or b
                }
            }
            if (rowChanged) bmp.setPixels(out, 0, w, 0, y, w, 1)
        }
        y0 = y1
    }
}

/** Capped overshoot allowed beyond the neighbourhood range [lo, hi]. */
internal fun sharpenOvershoot(lo: Float, hi: Float, fraction: Float): Float =
    min(8f, 0.05f * (hi - lo)) * fraction

/** Separable box blur of half-width [half]; indices clamp at the edges of the buffer. */
private fun boxBlur(src: FloatArray, dst: FloatArray, tmp: FloatArray, w: Int, rows: Int, half: Int) {
    val inv = 1f / (2 * half + 1)
    for (j in 0 until rows) {
        val rb = j * w
        for (x in 0 until w) {
            var s = 0f
            for (k in -half..half) s += src[rb + (x + k).coerceIn(0, w - 1)]
            tmp[rb + x] = s * inv
        }
    }
    for (j in 0 until rows) {
        val rb = j * w
        for (x in 0 until w) {
            var s = 0f
            for (k in -half..half) s += tmp[(j + k).coerceIn(0, rows - 1) * w + x]
            dst[rb + x] = s * inv
        }
    }
}

private fun maxFilter3(src: FloatArray, dst: FloatArray, tmp: FloatArray, w: Int, rows: Int) {
    for (j in 0 until rows) {
        val rb = j * w
        for (x in 0 until w) {
            tmp[rb + x] = max(src[rb + max(x - 1, 0)], max(src[rb + x], src[rb + min(x + 1, w - 1)]))
        }
    }
    for (j in 0 until rows) {
        val a = max(j - 1, 0) * w
        val b = j * w
        val c = min(j + 1, rows - 1) * w
        for (x in 0 until w) dst[b + x] = max(tmp[a + x], max(tmp[b + x], tmp[c + x]))
    }
}

/** dst = smoothstep(6, 24, per-pixel Sobel gradient magnitude of src). */
private fun sobelMask(src: FloatArray, dst: FloatArray, w: Int, rows: Int) {
    for (j in 0 until rows) {
        val a = max(j - 1, 0) * w
        val b = j * w
        val c = min(j + 1, rows - 1) * w
        for (x in 0 until w) {
            val xl = max(x - 1, 0)
            val xr = min(x + 1, w - 1)
            val gx = (src[a + xr] - src[a + xl]) + 2f * (src[b + xr] - src[b + xl]) + (src[c + xr] - src[c + xl])
            val gy = (src[c + xl] - src[a + xl]) + 2f * (src[c + x] - src[a + x]) + (src[c + xr] - src[a + xr])
            val g = sqrt(gx * gx + gy * gy) * 0.125f
            val t = ((g - SHARPEN_GRADIENT_LOW) / (SHARPEN_GRADIENT_HIGH - SHARPEN_GRADIENT_LOW)).coerceIn(0f, 1f)
            dst[b + x] = t * t * (3f - 2f * t)
        }
    }
}

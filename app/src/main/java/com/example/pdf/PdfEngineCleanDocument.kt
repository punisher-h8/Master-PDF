package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// The "Clean" document filter: divide every pixel by an estimate of the paper light so the
// paper becomes white everywhere (no shadows, no tint) and the ink stays dark, then stretch the
// levels, optionally keep the colour of stamps, and sharpen lightly. Everything is local, and
// only one extra full-size bitmap (the result) is ever allocated: the paper estimate lives on a
// 1/8-scale grid and the sharpening works on a few rows at a time.

private const val CLEAN_BLACK_POINT = 0.34f
private const val CLEAN_WHITE_POINT = 0.92f
private const val CLEAN_GAMMA = 1.12f
private const val CLEAN_COLOR_BOOST = 1.3f
private const val CLEAN_BACKGROUND_DIVISOR = 8
private const val CLEAN_MAX_FILTER_RADIUS = 5
private const val CLEAN_BLUR_RADIUS = 5f
private const val CLEAN_UNSHARP_RADIUS = 1.2f
private const val CLEAN_UNSHARP_PERCENT = 120
private const val CLEAN_UNSHARP_THRESHOLD = 2

// Guards for pages that are not a white sheet.
private const val CLEAN_ESTIMATE_FLOOR = 40f
private const val CLEAN_DARK_PAGE_P95 = 90f
private const val CLEAN_DARK_PAGE_BLEND = 0.5f

private const val CLEAN_GAMMA_LUT_SIZE = 1024
private const val CLEAN_STRIP_ROWS = 32

/**
 * Returns a NEW bitmap (never [source]) with the Clean look. [keepColor] true = "Clean" (colour
 * boosted 1.3x around the luminance), false = "Clean Gray". [source] is only read, never recycled.
 */
internal fun PdfEngine.applyCleanDocument(source: Bitmap, keepColor: Boolean): Bitmap {
    val w = source.width
    val h = source.height
    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    if (w == 0 || h == 0) return result

    val grid = cleanPaperGrid(source)
    val darkPage = cleanPercentile95(grid) < CLEAN_DARK_PAGE_P95
    val boost = if (keepColor) CLEAN_COLOR_BOOST else 0f
    // A dark page is not paper: do not stretch it to white. Its estimate is floored at the
    // darkness threshold itself and half of the input is blended back (below).
    val estimateFloor = if (darkPage) CLEAN_DARK_PAGE_P95 else CLEAN_ESTIMATE_FLOOR

    val lut = FloatArray(CLEAN_GAMMA_LUT_SIZE + 1) {
        (it.toFloat() / CLEAN_GAMMA_LUT_SIZE).pow(CLEAN_GAMMA)
    }

    // Horizontal interpolation tables from full-resolution x to grid columns.
    val gw = grid.width
    val gh = grid.height
    val x0 = IntArray(w)
    val x1 = IntArray(w)
    val xf = FloatArray(w)
    for (x in 0 until w) {
        val fx = ((x + 0.5f) * gw / w - 0.5f).coerceIn(0f, (gw - 1).toFloat())
        val i = fx.toInt()
        x0[x] = i
        x1[x] = min(i + 1, gw - 1)
        xf[x] = fx - i
    }

    val row = IntArray(w)
    val estRow = FloatArray(w * 3)
    val range = CLEAN_WHITE_POINT - CLEAN_BLACK_POINT
    for (y in 0 until h) {
        source.getPixels(row, 0, w, 0, y, w, 1)
        val fy = ((y + 0.5f) * gh / h - 0.5f).coerceIn(0f, (gh - 1).toFloat())
        val ya = fy.toInt()
        val yb = min(ya + 1, gh - 1)
        val yf = fy - ya
        for (c in 0 until 3) {
            val pa = grid.channels[c]
            for (x in 0 until w) {
                val top = pa[ya * gw + x0[x]] * (1f - xf[x]) + pa[ya * gw + x1[x]] * xf[x]
                val bottom = pa[yb * gw + x0[x]] * (1f - xf[x]) + pa[yb * gw + x1[x]] * xf[x]
                estRow[x * 3 + c] = max(top * (1f - yf) + bottom * yf, estimateFloor)
            }
        }
        for (x in 0 until w) {
            val p = row[x]
            val r0 = Color.red(p)
            val g0 = Color.green(p)
            val b0 = Color.blue(p)
            val nr = min(r0 / estRow[x * 3], 1.2f)
            val ng = min(g0 / estRow[x * 3 + 1], 1.2f)
            val nb = min(b0 / estRow[x * 3 + 2], 1.2f)
            val lum = nr * 0.299f + ng * 0.587f + nb * 0.114f
            val lr = cleanLevel(lum + (nr - lum) * boost, range, lut)
            val lg = cleanLevel(lum + (ng - lum) * boost, range, lut)
            val lb = cleanLevel(lum + (nb - lum) * boost, range, lut)
            var r = lr * 255f
            var g = lg * 255f
            var b = lb * 255f
            if (darkPage) {
                r = r * (1f - CLEAN_DARK_PAGE_BLEND) + r0 * CLEAN_DARK_PAGE_BLEND
                g = g * (1f - CLEAN_DARK_PAGE_BLEND) + g0 * CLEAN_DARK_PAGE_BLEND
                b = b * (1f - CLEAN_DARK_PAGE_BLEND) + b0 * CLEAN_DARK_PAGE_BLEND
            }
            row[x] = Color.rgb(r.roundToInt().coerceIn(0, 255), g.roundToInt().coerceIn(0, 255), b.roundToInt().coerceIn(0, 255))
        }
        result.setPixels(row, 0, w, 0, y, w, 1)
    }

    cleanUnsharpInPlace(result)
    return result
}

private fun cleanLevel(v: Float, range: Float, lut: FloatArray): Float {
    val t = ((v - CLEAN_BLACK_POINT) / range).coerceIn(0f, 1f)
    return lut[(t * CLEAN_GAMMA_LUT_SIZE).roundToInt()]
}

private class CleanGrid(val width: Int, val height: Int, val channels: Array<FloatArray>)

/**
 * Paper-light estimate on a 1/8-scale grid: block-average shrink, per-channel grey closing's
 * dilation (max filter, radius 5), then a Gaussian blur of radius 5.
 */
private fun cleanPaperGrid(source: Bitmap): CleanGrid {
    val w = source.width
    val h = source.height
    val gw = max(w / CLEAN_BACKGROUND_DIVISOR, 1)
    val gh = max(h / CLEAN_BACKGROUND_DIVISOR, 1)
    val sums = Array(3) { FloatArray(gw * gh) }
    val counts = IntArray(gw * gh)
    val row = IntArray(w)
    val cellX = IntArray(w) { min(it * gw / w, gw - 1) }
    for (y in 0 until h) {
        source.getPixels(row, 0, w, 0, y, w, 1)
        val base = min(y * gh / h, gh - 1) * gw
        for (x in 0 until w) {
            val p = row[x]
            val i = base + cellX[x]
            sums[0][i] += Color.red(p)
            sums[1][i] += Color.green(p)
            sums[2][i] += Color.blue(p)
            counts[i]++
        }
    }
    val kernel = cleanGaussianKernel(CLEAN_BLUR_RADIUS)
    val channels = Array(3) { c ->
        val avg = FloatArray(gw * gh) { sums[c][it] / max(counts[it], 1) }
        // Grey closing = dilate (ink disappears) then erode (paper level comes back exactly,
        // also on a lighting gradient), then blur.
        val dilated = cleanRankFilter(avg, gw, gh, CLEAN_MAX_FILTER_RADIUS, takeMax = true)
        val closed = cleanRankFilter(dilated, gw, gh, CLEAN_MAX_FILTER_RADIUS, takeMax = false)
        cleanBlur(closed, gw, gh, kernel)
    }
    return CleanGrid(gw, gh, channels)
}

private fun cleanRankFilter(src: FloatArray, w: Int, h: Int, radius: Int, takeMax: Boolean): FloatArray {
    val tmp = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var m = src[y * w + x]
        for (k in max(0, x - radius)..min(w - 1, x + radius)) {
            m = if (takeMax) max(m, src[y * w + k]) else min(m, src[y * w + k])
        }
        tmp[y * w + x] = m
    }
    val out = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var m = tmp[y * w + x]
        for (k in max(0, y - radius)..min(h - 1, y + radius)) {
            m = if (takeMax) max(m, tmp[k * w + x]) else min(m, tmp[k * w + x])
        }
        out[y * w + x] = m
    }
    return out
}

private fun cleanGaussianKernel(sigma: Float): FloatArray {
    val r = (sigma * 3f).toInt().coerceAtLeast(1)
    val k = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2f * sigma * sigma)) }
    val total = k.sum()
    for (i in k.indices) k[i] /= total
    return k
}

private fun cleanBlur(src: FloatArray, w: Int, h: Int, kernel: FloatArray): FloatArray {
    val r = kernel.size / 2
    val tmp = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var s = 0f
        for (k in -r..r) s += src[y * w + (x + k).coerceIn(0, w - 1)] * kernel[k + r]
        tmp[y * w + x] = s
    }
    val out = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var s = 0f
        for (k in -r..r) s += tmp[(y + k).coerceIn(0, h - 1) * w + x] * kernel[k + r]
        out[y * w + x] = s
    }
    return out
}

private fun cleanPercentile95(grid: CleanGrid): Float {
    val n = grid.width * grid.height
    val lum = FloatArray(n) {
        grid.channels[0][it] * 0.299f + grid.channels[1][it] * 0.587f + grid.channels[2][it] * 0.114f
    }
    lum.sort()
    return lum[min(n - 1, (n * 0.95f).toInt())]
}

/**
 * Unsharp mask (radius 1.2 px, 120 %, threshold 2) applied in place on [bmp], a band of rows at
 * a time, so no second full-size copy is needed. The rows above the current band were already
 * overwritten, so their original values are kept in [tail].
 */
private fun cleanUnsharpInPlace(bmp: Bitmap) {
    val w = bmp.width
    val h = bmp.height
    val kernel = cleanGaussianKernel(CLEAN_UNSHARP_RADIUS)
    val r = kernel.size / 2
    val amount = CLEAN_UNSHARP_PERCENT / 100f
    val band = CLEAN_STRIP_ROWS
    val buf = IntArray((band + 2 * r) * w)
    val horiz = FloatArray((band + 2 * r) * w * 3)
    var tail: IntArray? = null // original rows y0-r until y0, r rows

    var y0 = 0
    while (y0 < h) {
        val y1 = min(y0 + band, h)
        val rows = y1 - y0 + 2 * r // buffer row j holds image row y0 - r + j (clamped)
        for (j in 0 until rows) {
            val iy = y0 - r + j
            val dst = j * w
            if (iy < 0) {
                // replicate row 0 (original: row 0 is not yet touched)
                bmp.getPixels(buf, dst, w, 0, 0, w, 1)
            } else if (iy < y0) {
                System.arraycopy(tail!!, (iy - (y0 - r)) * w, buf, dst, w)
            } else {
                bmp.getPixels(buf, dst, w, 0, min(iy, h - 1), w, 1)
            }
        }
        // Save the original rows y1-r until y1 for the next band.
        val nextTail = IntArray(r * w)
        for (k in 0 until r) {
            val j = (y1 - r + k) - (y0 - r)
            if (j in 0 until rows) System.arraycopy(buf, j * w, nextTail, k * w, w)
        }
        // Horizontal blur of every buffered row.
        for (j in 0 until rows) {
            for (x in 0 until w) {
                var sr = 0f
                var sg = 0f
                var sb = 0f
                for (k in -r..r) {
                    val p = buf[j * w + (x + k).coerceIn(0, w - 1)]
                    val wk = kernel[k + r]
                    sr += Color.red(p) * wk
                    sg += Color.green(p) * wk
                    sb += Color.blue(p) * wk
                }
                val o = (j * w + x) * 3
                horiz[o] = sr
                horiz[o + 1] = sg
                horiz[o + 2] = sb
            }
        }
        // Vertical blur, then sharpen the band's own rows.
        val out = IntArray(w)
        for (y in y0 until y1) {
            val jc = y - y0 + r
            for (x in 0 until w) {
                var br = 0f
                var bg = 0f
                var bb = 0f
                for (k in -r..r) {
                    val o = ((jc + k) * w + x) * 3
                    val wk = kernel[k + r]
                    br += horiz[o] * wk
                    bg += horiz[o + 1] * wk
                    bb += horiz[o + 2] * wk
                }
                val p = buf[jc * w + x]
                out[x] = Color.rgb(
                    cleanSharpenChannel(Color.red(p), br, amount),
                    cleanSharpenChannel(Color.green(p), bg, amount),
                    cleanSharpenChannel(Color.blue(p), bb, amount)
                )
            }
            bmp.setPixels(out, 0, w, 0, y, w, 1)
        }
        tail = nextTail
        y0 = y1
    }
}

private fun cleanSharpenChannel(v: Int, blurred: Float, amount: Float): Int {
    val d = v - blurred
    if (kotlin.math.abs(d) < CLEAN_UNSHARP_THRESHOLD) return v
    return (v + amount * d).roundToInt().coerceIn(0, 255)
}

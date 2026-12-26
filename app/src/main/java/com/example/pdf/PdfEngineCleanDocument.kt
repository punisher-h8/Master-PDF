package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// The "Clean" document filter: divide every pixel by an estimate of the paper light so the
// paper becomes white everywhere (no shadows, no tint) and the ink stays dark, then stretch the
// levels, optionally keep the colour of stamps, and sharpen lightly. Everything is local, and
// no full-size memory beyond the destination bitmap is used: the paper estimate lives on a
// 80-cell grid (on the long side), the pass works on one row and the sharpening on a few rows at a time.

private const val CLEAN_BLACK_POINT = 0.34f
private const val CLEAN_WHITE_POINT = 0.92f
private const val CLEAN_GAMMA = 1.12f
private const val CLEAN_COLOR_BOOST = 1.3f
private const val CLEAN_GRID_LONG_SIDE = 80
private const val CLEAN_MAX_FILTER_RADIUS = 5
private const val CLEAN_BLUR_RADIUS = 5f
internal const val CLEAN_UNSHARP_RADIUS = 1.2f
internal const val CLEAN_UNSHARP_PERCENT = 120
private const val CLEAN_UNSHARP_THRESHOLD = 2

// Guards for pages that are not a white sheet.
internal const val CLEAN_ESTIMATE_FLOOR = 40f
internal const val CLEAN_DARK_RAMP_START = 75f
internal const val CLEAN_DARK_RAMP_END = 105f
internal const val CLEAN_DARK_FLOOR = 90f
internal const val CLEAN_DARK_PAGE_BLEND = 0.5f

private const val CLEAN_GAMMA_LUT_SIZE = 1024
private const val CLEAN_STRIP_ROWS = 32

/**
 * Returns a NEW bitmap (never [source]) with the Clean look. [keepColor] true = "Clean" (colour
 * boosted 1.3x around the luminance), false = "Clean Gray". [source] is only read, never
 * modified or recycled.
 */
internal fun PdfEngine.applyCleanDocument(source: Bitmap, keepColor: Boolean): Bitmap {
    val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    cleanDocumentInto(source, result, keepColor)
    return result
}

/**
 * Pipeline entry for CLEAN / CLEAN_GRAY (NATURAL has its own processNaturalStage with the same bitmap rules): filter and intensity blend (sharpening stays in the
 * caller). [rotated] is the page after rotation (it may be [source] itself); [source] is the
 * caller's bitmap, which is only read, never written or recycled. A rotated page is first
 * copied through a canvas into a fresh ARGB_8888 bitmap (a guaranteed readable, mutable base)
 * and [rotated] is recycled at once. Live full-size bitmaps of the page, besides the caller's
 * [source]:
 *  - no rotation, intensity 100 or below: 1 (the result)
 *  - rotation, intensity 100: 2 for a moment (rotated + base), then 1 (base filtered in place)
 *  - rotation, intensity below 100: 2 (the base as the "original", and the result), after the
 *    same 2-for-a-moment copy step; the blend runs in place on the result
 * The returned bitmap may be an own bitmap only; it is never [source].
 */
internal fun PdfEngine.processCleanStage(
    source: Bitmap,
    rotated: Bitmap,
    keepColor: Boolean,
    intensityPercent: Int
): Bitmap = processInPlaceFilterStage(source, rotated, intensityPercent) { from, to ->
    cleanDocumentInto(from, to, keepColor)
}

/**
 * The shared body of [processCleanStage] (and of the Natural filter's stage): [worker] reads its
 * first bitmap and writes its second, which may be the same bitmap (in place). See
 * [processCleanStage] for the bitmap accounting.
 */
internal fun PdfEngine.processInPlaceFilterStage(
    source: Bitmap,
    rotated: Bitmap,
    intensityPercent: Int,
    worker: (from: Bitmap, to: Bitmap) -> Unit
): Bitmap {
    val intensity = intensityPercent.coerceIn(0, 100)
    val base: Bitmap = if (rotated === source) {
        source
    } else if (rotated.isMutable && rotated.config == Bitmap.Config.ARGB_8888 && canReadPixels(rotated)) {
        // `rotated` is a bitmap processScannedBitmap just made (never `source`, checked above),
        // already readable and writable: it is the in-place base, so no second full-size copy.
        rotated
    } else {
        val copy = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        Canvas(copy).drawBitmap(rotated, 0f, 0f, null)
        rotated.recycle() // the caller's own guard may recycle it again: harmless
        copy
    }
    val own = base !== source
    if (intensity == 0) {
        return if (own) base else source.copy(Bitmap.Config.ARGB_8888, true)
    }
    if (intensity == 100 && own) {
        worker(base, base)
        return base
    }
    val dest = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
    worker(base, dest)
    if (intensity < 100) cleanBlendInPlace(base, dest, intensity)
    if (own) base.recycle()
    return dest
}

/** Some bitmaps (Robolectric's rotated ones) are not readable with getPixels: then copy. */
private fun canReadPixels(bitmap: Bitmap): Boolean = try {
    bitmap.getPixels(IntArray(1), 0, 1, 0, 0, 1, 1)
    true
} catch (_: Throwable) {
    false
}

/** dest = original * (100 - pct) + dest * pct, row by row, in place on [dest]. */
private fun cleanBlendInPlace(original: Bitmap, dest: Bitmap, pct: Int) {
    val w = dest.width
    val h = dest.height
    val a = IntArray(w)
    val b = IntArray(w)
    val inv = 100 - pct
    for (y in 0 until h) {
        original.getPixels(a, 0, w, 0, y, w, 1)
        dest.getPixels(b, 0, w, 0, y, w, 1)
        for (x in 0 until w) {
            val o = a[x]
            val f = b[x]
            val r = (((o shr 16) and 255) * inv + ((f shr 16) and 255) * pct) / 100
            val g = (((o shr 8) and 255) * inv + ((f shr 8) and 255) * pct) / 100
            val bl = ((o and 255) * inv + (f and 255) * pct) / 100
            b[x] = (255 shl 24) or (r shl 16) or (g shl 8) or bl
        }
        dest.setPixels(b, 0, w, 0, y, w, 1)
    }
}

/**
 * The worker. [dest] may be the same bitmap as [source] (in place): the paper grid is fully
 * computed from [source] before the first write, and each row is read before it is written.
 * Besides [dest] no full-size memory is used (rows and a few bands only).
 */
internal fun cleanDocumentInto(source: Bitmap, dest: Bitmap, keepColor: Boolean) {
    val w = source.width
    val h = source.height
    if (w == 0 || h == 0) return

    val grid = cleanPaperGrid(source)
    // 1 = fully dark page (95th percentile of the paper estimate <= 75), 0 = a normal page
    // (>= 105), a smooth ramp in between so two similar pages never look wildly different.
    val dark = ((CLEAN_DARK_RAMP_END - cleanPercentile95(grid)) /
        (CLEAN_DARK_RAMP_END - CLEAN_DARK_RAMP_START)).coerceIn(0f, 1f)
    val blend = CLEAN_DARK_PAGE_BLEND * dark
    val estimateFloor = CLEAN_ESTIMATE_FLOOR + (CLEAN_DARK_FLOOR - CLEAN_ESTIMATE_FLOOR) * dark
    val boost = if (keepColor) CLEAN_COLOR_BOOST else 0f

    val lut = FloatArray(CLEAN_GAMMA_LUT_SIZE + 1) {
        (it.toFloat() / CLEAN_GAMMA_LUT_SIZE).pow(CLEAN_GAMMA)
    }

    val columns = CleanColumnMap(w, grid.width)
    val x0 = columns.x0
    val x1 = columns.x1
    val xf = columns.xf

    val row = IntArray(w)
    val vert = Array(3) { FloatArray(grid.width) }
    val range = CLEAN_WHITE_POINT - CLEAN_BLACK_POINT
    for (y in 0 until h) {
        source.getPixels(row, 0, w, 0, y, w, 1)
        cleanInterpolateRow(grid, y, h, vert)
        val v0 = vert[0]
        val v1 = vert[1]
        val v2 = vert[2]
        for (x in 0 until w) {
            val a = x0[x]
            val b = x1[x]
            val f = xf[x]
            val er = max(v0[a] + (v0[b] - v0[a]) * f, estimateFloor)
            val eg = max(v1[a] + (v1[b] - v1[a]) * f, estimateFloor)
            val eb = max(v2[a] + (v2[b] - v2[a]) * f, estimateFloor)
            val p = row[x]
            val r0 = (p shr 16) and 255
            val g0 = (p shr 8) and 255
            val b0 = p and 255
            val nr = min(r0 / er, 1.2f)
            val ng = min(g0 / eg, 1.2f)
            val nb = min(b0 / eb, 1.2f)
            val lum = nr * 0.299f + ng * 0.587f + nb * 0.114f
            var r = cleanLevel(lum + (nr - lum) * boost, range, lut) * 255f
            var g = cleanLevel(lum + (ng - lum) * boost, range, lut) * 255f
            var bl = cleanLevel(lum + (nb - lum) * boost, range, lut) * 255f
            if (blend > 0f) {
                r += (r0 - r) * blend
                g += (g0 - g) * blend
                bl += (b0 - bl) * blend
            }
            row[x] = (255 shl 24) or
                (r.roundToInt().coerceIn(0, 255) shl 16) or
                (g.roundToInt().coerceIn(0, 255) shl 8) or
                bl.roundToInt().coerceIn(0, 255)
        }
        dest.setPixels(row, 0, w, 0, y, w, 1)
    }

    cleanUnsharpInPlace(dest)
}

/** For each image column: the two grid columns to interpolate between and the weight of the second. */
internal class CleanColumnMap(w: Int, gw: Int) {
    val x0 = IntArray(w)
    val x1 = IntArray(w)
    val xf = FloatArray(w)

    init {
        for (x in 0 until w) {
            val fx = ((x + 0.5f) * gw / w - 0.5f).coerceIn(0f, (gw - 1).toFloat())
            val i = fx.toInt()
            x0[x] = i
            x1[x] = min(i + 1, gw - 1)
            xf[x] = fx - i
        }
    }
}

/** Fills [vert] (3 channels x grid width) with the grid interpolated vertically at image row [y] of [h]. */
internal fun cleanInterpolateRow(grid: CleanGrid, y: Int, h: Int, vert: Array<FloatArray>) {
    val gw = grid.width
    val gh = grid.height
    val fy = ((y + 0.5f) * gh / h - 0.5f).coerceIn(0f, (gh - 1).toFloat())
    val ya = fy.toInt()
    val yb = min(ya + 1, gh - 1)
    val yf = fy - ya
    for (c in 0 until 3) {
        val g = grid.channels[c]
        val v = vert[c]
        for (i in 0 until gw) v[i] = g[ya * gw + i] * (1f - yf) + g[yb * gw + i] * yf
    }
}

private fun cleanLevel(v: Float, range: Float, lut: FloatArray): Float {
    val t = ((v - CLEAN_BLACK_POINT) / range).coerceIn(0f, 1f)
    return lut[(t * CLEAN_GAMMA_LUT_SIZE).roundToInt()]
}

internal class CleanGrid(val width: Int, val height: Int, val channels: Array<FloatArray>)

/**
 * Paper-light estimate on an 80-cells-on-the-long-side grid: block-average shrink, per-channel grey closing's
 * dilation (max filter, radius 5), then a Gaussian blur of radius 5.
 */
internal fun cleanPaperGrid(source: Bitmap): CleanGrid {
    val w = source.width
    val h = source.height
    // The grid is a fixed number of cells on the page's long side (80), so the closing window
    // covers the same part of the page in the 1400 px preview and in the 3600 px export. (A
    // fixed pixel divisor made the window 19 mm in the preview but 7 mm in the export.) For the
    // 460x644 sample this is exactly the old 1/8 scale. Cost stays O(pixels): one pass.
    val cell = max(max(w, h).toFloat() / CLEAN_GRID_LONG_SIDE, 1f)
    val gw = max((w / cell).roundToInt(), 1)
    val gh = max((h / cell).roundToInt(), 1)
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
            sums[0][i] += (p shr 16) and 255
            sums[1][i] += (p shr 8) and 255
            sums[2][i] += p and 255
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

internal fun cleanGaussianKernel(sigma: Float): FloatArray {
    val r = (sigma * 3f).toInt().coerceAtLeast(1)
    val k = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2f * sigma * sigma)) }
    val total = k.sum()
    for (i in k.indices) k[i] /= total
    return k
}

private fun cleanBlur(src: FloatArray, w: Int, h: Int, kernel: FloatArray): FloatArray {
    val r = kernel.size / 2
    val tmp = FloatArray(w * h)
    for (y in 0 until h) {
        val base = y * w
        for (x in 0 until w) {
            var s = 0f
            if (x >= r && x < w - r) {
                for (k in -r..r) s += src[base + x + k] * kernel[k + r]
            } else {
                for (k in -r..r) s += src[base + (x + k).coerceIn(0, w - 1)] * kernel[k + r]
            }
            tmp[base + x] = s
        }
    }
    val out = FloatArray(w * h)
    for (y in 0 until h) {
        val interior = y >= r && y < h - r
        for (x in 0 until w) {
            var s = 0f
            if (interior) {
                for (k in -r..r) s += tmp[(y + k) * w + x] * kernel[k + r]
            } else {
                for (k in -r..r) s += tmp[(y + k).coerceIn(0, h - 1) * w + x] * kernel[k + r]
            }
            out[y * w + x] = s
        }
    }
    return out
}

internal fun cleanGridLuminance(grid: CleanGrid): FloatArray = FloatArray(grid.width * grid.height) {
    grid.channels[0][it] * 0.299f + grid.channels[1][it] * 0.587f + grid.channels[2][it] * 0.114f
}

internal fun cleanPercentile95(grid: CleanGrid): Float {
    val lum = cleanGridLuminance(grid)
    lum.sort()
    return lum[min(lum.size - 1, (lum.size * 0.95f).toInt())]
}

/**
 * Unsharp mask (radius 1.2 px, 120 %, threshold 2) applied in place on [bmp], a band of rows at
 * a time, so no second full-size copy is needed. The rows above the current band were already
 * overwritten, so their original values are kept in [tail].
 */
internal fun cleanUnsharpInPlace(bmp: Bitmap, percent: Int = CLEAN_UNSHARP_PERCENT) {
    val w = bmp.width
    val h = bmp.height
    val kernel = cleanGaussianKernel(CLEAN_UNSHARP_RADIUS)
    val r = kernel.size / 2
    val amount = percent / 100f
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
                val rowBase = j * w
                if (x >= r && x < w - r) {
                    for (k in -r..r) {
                        val p = buf[rowBase + x + k]
                        val wk = kernel[k + r]
                        sr += ((p shr 16) and 255) * wk
                        sg += ((p shr 8) and 255) * wk
                        sb += (p and 255) * wk
                    }
                } else {
                    for (k in -r..r) {
                        val p = buf[rowBase + (x + k).coerceIn(0, w - 1)]
                        val wk = kernel[k + r]
                        sr += ((p shr 16) and 255) * wk
                        sg += ((p shr 8) and 255) * wk
                        sb += (p and 255) * wk
                    }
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
                out[x] = (255 shl 24) or
                    (cleanSharpenChannel((p shr 16) and 255, br, amount) shl 16) or
                    (cleanSharpenChannel((p shr 8) and 255, bg, amount) shl 8) or
                    cleanSharpenChannel(p and 255, bb, amount)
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

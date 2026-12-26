package com.example.pdf

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// The "Natural" document filter: like Clean it divides every pixel by an estimate of the paper
// light (so shadows and uneven light go away), but the paper is not forced to white: it is
// brought to a light, slightly tinted target that keeps half of the page's own tint (cream stays
// warm, blue paper stays blue). No colour boost and no gamma. It reuses Clean's paper grid, dark
// page ramp, in-place stage and unsharp mask; the paper colour comes from the grid, never from
// the full-size bitmap.

private const val NATURAL_PAPER_TARGET = 0.94f
private const val NATURAL_TINT_KEEP = 0.5f
private const val NATURAL_BLACK_LEVEL = 0.16f
private const val NATURAL_PAPER_PERCENTILE = 0.6f
private const val NATURAL_UNSHARP_PERCENT = 80

/** Returns a NEW bitmap (never [source]) with the Natural look. [source] is only read. */
internal fun PdfEngine.applyNaturalDocument(source: Bitmap): Bitmap {
    val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    naturalDocumentInto(source, result)
    return result
}

/** Pipeline entry for NATURAL: same bitmap accounting as [processCleanStage]. */
internal fun PdfEngine.processNaturalStage(
    source: Bitmap,
    rotated: Bitmap,
    intensityPercent: Int
): Bitmap = processInPlaceFilterStage(source, rotated, intensityPercent) { from, to ->
    naturalDocumentInto(from, to)
}

/**
 * The page paper colour from the grid: per-channel median of the estimate over the cells whose
 * luminance is at or above the 60th percentile of the estimate's luminance.
 */
private fun naturalPaperColor(grid: CleanGrid): FloatArray {
    val lum = cleanGridLuminance(grid)
    val sorted = lum.copyOf().also { it.sort() }
    val threshold = sorted[min(sorted.size - 1, (sorted.size * NATURAL_PAPER_PERCENTILE).toInt())]
    var count = 0
    for (v in lum) if (v >= threshold) count++
    return FloatArray(3) { c ->
        val picked = FloatArray(count)
        var k = 0
        for (i in lum.indices) if (lum[i] >= threshold) picked[k++] = grid.channels[c][i]
        picked.sort()
        picked[picked.size / 2]
    }
}

/**
 * The worker. [dest] may be [source] (in place): the paper grid is fully computed from [source]
 * before the first write and each row is read before it is written.
 */
internal fun naturalDocumentInto(source: Bitmap, dest: Bitmap) {
    val w = source.width
    val h = source.height
    if (w == 0 || h == 0) return

    val grid = cleanPaperGrid(source)
    val dark = ((CLEAN_DARK_RAMP_END - cleanPercentile95(grid)) /
        (CLEAN_DARK_RAMP_END - CLEAN_DARK_RAMP_START)).coerceIn(0f, 1f)
    val blend = CLEAN_DARK_PAGE_BLEND * dark
    val estimateFloor = CLEAN_ESTIMATE_FLOOR + (CLEAN_DARK_FLOOR - CLEAN_ESTIMATE_FLOOR) * dark

    // Target paper colour: the page tint, softened to half, at 94 % of full light.
    val paper = naturalPaperColor(grid)
    val paperLum = paper[0] * 0.299f + paper[1] * 0.587f + paper[2] * 0.114f
    val target = FloatArray(3) { c ->
        val tint = if (paperLum > 1f) paper[c] / paperLum else 1f
        val soft = 1f + (tint - 1f) * NATURAL_TINT_KEEP
        (NATURAL_PAPER_TARGET * 255f * soft).coerceIn(0f, 255f)
    }
    val tr = target[0]
    val tg = target[1]
    val tb = target[2]
    val levelsScale = 1f / (255f * (1f - NATURAL_BLACK_LEVEL))
    val levelsBase = NATURAL_BLACK_LEVEL / (1f - NATURAL_BLACK_LEVEL)

    val columns = CleanColumnMap(w, grid.width)
    val x0 = columns.x0
    val x1 = columns.x1
    val xf = columns.xf
    val row = IntArray(w)
    val vert = Array(3) { FloatArray(grid.width) }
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
            // out = levels(clamp(n * T)), gamma 1.0
            var r = ((min(nr * tr, 255f) * levelsScale - levelsBase)).coerceIn(0f, 1f) * 255f
            var g = ((min(ng * tg, 255f) * levelsScale - levelsBase)).coerceIn(0f, 1f) * 255f
            var bl = ((min(nb * tb, 255f) * levelsScale - levelsBase)).coerceIn(0f, 1f) * 255f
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

    cleanUnsharpInPlace(dest, NATURAL_UNSHARP_PERCENT)
}

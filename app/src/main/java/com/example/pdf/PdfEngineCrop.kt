package com.example.pdf

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.example.data.CropPoint
import com.example.data.CropQuad
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val SUGGEST_MAX_SIDE = 320
private const val SUGGEST_BLUR_RADIUS = 2
/** Bright and dark must differ by at least this much (0..255), else it is only noise. */
private const val SUGGEST_MIN_CONTRAST = 20
private const val SUGGEST_MIN_AREA = 0.20f
private const val SUGGEST_MAX_AREA = 0.97f
private const val SUGGEST_MIN_BOX_COVERAGE = 0.60f
/** How far every edge of a found page moves inwards, as a part of the image's longer side. */
private const val SUGGEST_EDGE_MARGIN = 0.006f

/**
 * Cuts [quad] (normalised to [source]) out of [source] and straightens it into a rectangle.
 * Width and height are the longer of the opposite edges, scaled down together so that neither
 * the longest side nor the pixel count exceeds the source's. Always a new bitmap; [source] is only read. An unusable quad gives a plain copy.
 */
internal fun PdfEngine.warpToQuad(source: Bitmap, quad: CropQuad): Bitmap {
    fun copy() = source.copy(Bitmap.Config.ARGB_8888, true)
    if (!quad.isUsable()) return copy()

    val w = source.width.toFloat()
    val h = source.height.toFloat()
    fun length(a: CropPoint, b: CropPoint) = hypot((a.x - b.x) * w, (a.y - b.y) * h)
    val rawWidth = max(length(quad.topLeft, quad.topRight), length(quad.bottomLeft, quad.bottomRight))
    val rawHeight = max(length(quad.topLeft, quad.bottomLeft), length(quad.topRight, quad.bottomRight))
    val scale = minOf(1f, max(w, h) / max(rawWidth, rawHeight), sqrt(w * h / (rawWidth * rawHeight)))
    // Rounded down when a cap applies, so that rounding cannot go over it.
    fun scaled(side: Float) = (if (scale < 1f) (side * scale).toInt() else side.roundToInt()).coerceAtLeast(1)
    val outWidth = scaled(rawWidth)
    val outHeight = scaled(rawHeight)

    val from = floatArrayOf(
        quad.topLeft.x * w, quad.topLeft.y * h, quad.topRight.x * w, quad.topRight.y * h,
        quad.bottomRight.x * w, quad.bottomRight.y * h, quad.bottomLeft.x * w, quad.bottomLeft.y * h
    )
    val right = outWidth.toFloat()
    val bottom = outHeight.toFloat()
    val to = floatArrayOf(0f, 0f, right, 0f, right, bottom, 0f, bottom)
    val matrix = Matrix()
    if (!matrix.setPolyToPoly(from, 0, to, 0, 4)) return copy()

    val out = createBitmap(outWidth, outHeight)
    // A clamped shader instead of drawBitmap: no half-transparent rim where the quad touches
    // the edge of the source.
    val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    shader.setLocalMatrix(matrix)
    Canvas(out).drawRect(0f, 0f, right, bottom, Paint(Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
    return out
}

/**
 * Best-effort corners of a bright page on a darker background, for a first suggestion the user
 * can correct. Never throws; the full image when unsure, so applying it trims nothing. [source] is only read.
 */
fun PdfEngine.suggestQuad(source: Bitmap): CropQuad {
    val found = try {
        findBrightPage(source)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
    return found ?: CropQuad.full()
}

private fun findBrightPage(source: Bitmap): CropQuad? {
    val scale = min(1f, SUGGEST_MAX_SIDE.toFloat() / max(source.width, source.height))
    val w = (source.width * scale).roundToInt().coerceAtLeast(1)
    val h = (source.height * scale).roundToInt().coerceAtLeast(1)
    val small = source.scale(w, h)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== source) small.recycle()

    val gray = IntArray(w * h) {
        val p = pixels[it]
        (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
    }
    val blurred = boxBlur(gray, w, h)
    val threshold = otsuThreshold(blurred) ?: return null
    return pageComponentQuad(BooleanArray(w * h) { blurred[it] > threshold }, w, h)?.insideEdges(w, h)
}

/**
 * The quad with every edge moved inwards by [SUGGEST_EDGE_MARGIN]. Corners exactly on the border
 * of the page took a strip of the dark table, a pixel or so wide, into the crop, and the Clean
 * filter made a black line of it. Unchanged if it would no longer be usable.
 */
private fun CropQuad.insideEdges(w: Int, h: Int): CropQuad {
    val margin = SUGGEST_EDGE_MARGIN * max(w, h)
    val corners = listOf(topLeft, topRight, bottomRight, bottomLeft)
    // In pixels, a corner moves along both edges that meet in it, by margin / sin(its angle):
    // that shifts each of the two edges by exactly the margin.
    val moved = corners.indices.map { i ->
        val x = corners[i].x * w
        val y = corners[i].y * h
        val before = corners[(i + 3) % 4]
        val after = corners[(i + 1) % 4]
        val ax = before.x * w - x
        val ay = before.y * h - y
        val bx = after.x * w - x
        val by = after.y * h - y
        val cross = bx * ay - by * ax // |a| |b| sin, positive in a usable (clockwise) quad
        val alongA = margin * hypot(bx, by) / cross
        val alongB = margin * hypot(ax, ay) / cross
        CropPoint((x + ax * alongA + bx * alongB) / w, (y + ay * alongA + by * alongB) / h)
    }
    return CropQuad(moved[0], moved[1], moved[2], moved[3]).takeIf { it.isUsable() } ?: this
}

/** Mean of the (2r+1)^2 window, cut at the image edges. */
private fun boxBlur(values: IntArray, w: Int, h: Int): IntArray {
    val r = SUGGEST_BLUR_RADIUS
    return IntArray(w * h) { i ->
        val cx = i % w
        val cy = i / w
        var sum = 0
        var count = 0
        for (y in max(0, cy - r)..min(h - 1, cy + r)) {
            for (x in max(0, cx - r)..min(w - 1, cx + r)) {
                sum += values[y * w + x]
                count++
            }
        }
        sum / count
    }
}

/** The level that best separates dark from bright (bright is above it), null without contrast. */
private fun otsuThreshold(values: IntArray): Int? {
    val histogram = IntArray(256)
    for (v in values) histogram[v]++
    val total = values.size
    val totalSum = values.sumOf { it.toLong() }
    var darkCount = 0
    var darkSum = 0L
    var best = -1.0
    var threshold: Int? = null
    for (level in 0..254) {
        darkCount += histogram[level]
        darkSum += level.toLong() * histogram[level]
        val brightCount = total - darkCount
        if (darkCount == 0) continue
        if (brightCount == 0) break
        val gap = (totalSum - darkSum).toDouble() / brightCount - darkSum.toDouble() / darkCount
        val variance = darkCount.toDouble() * brightCount * gap * gap
        if (variance > best) {
            best = variance
            threshold = if (gap >= SUGGEST_MIN_CONTRAST) level else null
        }
    }
    return threshold
}

/**
 * Corners of the largest 4-connected bright area that can be a page, null if there is none. Also
 * null when that area may only be the inside of a frame printed on a page that fills the photo:
 * a bright area on more than two borders is larger, or runs along all four.
 */
private fun pageComponentQuad(bright: BooleanArray, w: Int, h: Int): CropQuad? {
    val imageArea = w * h
    val queue = IntArray(imageArea)
    var bestArea = 0
    var bestQuad: CropQuad? = null
    var largestRejected = 0
    for (start in 0 until imageArea) {
        if (!bright[start]) continue
        var head = 0
        var tail = 0
        // Extreme pixels: top-left and bottom-right by x+y, top-right and bottom-left by x-y.
        var tl = start
        var tr = start
        var br = start
        var bl = start
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        bright[start] = false // visited
        queue[tail++] = start
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x + y < tl % w + tl / w) tl = i
            if (x + y > br % w + br / w) br = i
            if (x - y > tr % w - tr / w) tr = i
            if (x - y < bl % w - bl / w) bl = i
            minX = min(minX, x)
            maxX = max(maxX, x)
            minY = min(minY, y)
            maxY = max(maxY, y)
            if (x > 0 && bright[i - 1]) { bright[i - 1] = false; queue[tail++] = i - 1 }
            if (x < w - 1 && bright[i + 1]) { bright[i + 1] = false; queue[tail++] = i + 1 }
            if (y > 0 && bright[i - w]) { bright[i - w] = false; queue[tail++] = i - w }
            if (y < h - 1 && bright[i + w]) { bright[i + w] = false; queue[tail++] = i + w }
        }
        val area = tail
        val borders = listOf(minX == 0, maxX == w - 1, minY == 0, maxY == h - 1).count { it }
        if (borders == 4) return null
        if (borders > 2) {
            largestRejected = max(largestRejected, area)
            continue
        }
        if (area <= bestArea) continue
        if (area < SUGGEST_MIN_AREA * imageArea || area > SUGGEST_MAX_AREA * imageArea) continue
        bestArea = area
        // The outer corner of each extreme pixel, normalised.
        fun corner(i: Int, dx: Int, dy: Int) = CropPoint((i % w + dx).toFloat() / w, (i / w + dy).toFloat() / h)
        val quad = CropQuad(corner(tl, 0, 0), corner(tr, 1, 0), corner(br, 1, 1), corner(bl, 0, 1))
        val boxArea = (maxX - minX + 1).toFloat() / w * (maxY - minY + 1) / h
        bestQuad = quad.takeIf { it.isUsable() && it.area() >= SUGGEST_MIN_BOX_COVERAGE * boxArea }
    }
    return bestQuad.takeIf { largestRejected <= bestArea }
}

package com.example.data

import android.net.Uri
import kotlin.math.hypot

enum class PdfSourceType(val label: String) {
    IMPORTED("Imported"),
    CREATED("Created"),
    SCANNED("Scanned"),
    IMAGES("Photos"),
    MERGED("Merged"),
    EXTRACTED("Extracted"),
    EDITED("Edited"),
    WATERMARKED("Watermark"),
    GUIDE("Guide"),
    N_UP("Multi-page Layout")
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    FAVORITES("Favorites"),
    CREATED("My Projects"),
    IMPORTED("Imported")
}

enum class PaperStyle(val label: String, val subtitle: String) {
    EDITORIAL_CLASSIC("Editorial Classic", "Warm serif headings & crisp rule lines"),
    CLEAN_MODERN("Clean Modern", "Minimal sans-serif with spacious margins"),
    WARM_IVORY("Archival Ivory", "Tinted paper stock with bookplate header"),
    GRID_NOTES("Studio Grid", "Subtle dot-grid stationery for structured notes")
}

enum class PageSizePreset(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4 (210 × 297 mm)", 595, 842),
    LETTER("US Letter (8.5 × 11 in)", 612, 792)
}

enum class ImageFitMode(val label: String) {
    FIT_MARGIN("Framed Margin"),
    FULL_BLEED("Edge to Edge")
}

enum class ReadingMode(val label: String) {
    DAYLIGHT("Daylight"),
    SEPIA("Sepia"),
    NIGHT_INK("Night Ink")
}

enum class ScanFilterMode(val label: String) {
    MAGIC_SCAN("Magic Scan"),
    BLACK_WHITE("B&W Doc"),
    GRAYSCALE("Grayscale"),
    WARM_ARCHIVE("Warm Paper"),
    ORIGINAL("Original"),
    SHADOW_REMOVAL("Shadow Clean"),
    AUTO_ENHANCE("Auto Enhance"),
    CLEAN("Clean Doc"),
    CLEAN_GRAY("Clean Gray"),
    NATURAL("Natural")
}

enum class ExportImageFormat(val label: String, val mimeType: String, val extension: String) {
    PNG("PNG (Lossless)", "image/png", "png"),
    JPEG("JPEG (Compact)", "image/jpeg", "jpg")
}

/** A point of an image, as fractions (0..1) of its width and height. */
data class CropPoint(val x: Float, val y: Float)

/**
 * The four corners of a page inside its photo, normalised to the UPRIGHT image (before
 * [ScannedPageItem.rotationDegrees]). The names are geometric and never mirror in RTL.
 */
data class CropQuad(
    val topLeft: CropPoint,
    val topRight: CropPoint,
    val bottomRight: CropPoint,
    val bottomLeft: CropPoint
) {
    private val corners get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    /** Signed area as a fraction of the image (positive when the corners run clockwise). */
    internal fun area(): Float {
        val c = corners
        return c.indices.sumOf { i ->
            val a = c[i]
            val b = c[(i + 1) % 4]
            (a.x * b.y - b.x * a.y).toDouble()
        }.toFloat() / 2f
    }

    /**
     * True when the page can be cut out: inside the image, convex and clockwise (so neither
     * self-intersecting nor mirrored), at least 5 % of the image, no edge under 3 % of its side.
     */
    fun isUsable(): Boolean {
        val c = corners
        if (c.any { it.x !in 0f..1f || it.y !in 0f..1f }) return false
        for (i in 0..3) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val next = c[(i + 2) % 4]
            if (hypot(b.x - a.x, b.y - a.y) < MIN_EDGE) return false
            // Four strict turns the same way = convex, no crossing, no three corners in a line.
            val turn = (b.x - a.x) * (next.y - b.y) - (b.y - a.y) * (next.x - b.x)
            if (turn <= MIN_TURN) return false
        }
        return area() >= MIN_AREA
    }

    /** Every corner moved towards the centre; [fraction] of the side for the full quad. */
    fun inset(fraction: Float): CropQuad {
        val cx = corners.map { it.x }.average().toFloat()
        val cy = corners.map { it.y }.average().toFloat()
        fun move(p: CropPoint) = CropPoint(p.x + (cx - p.x) * 2 * fraction, p.y + (cy - p.y) * 2 * fraction)
        return CropQuad(move(topLeft), move(topRight), move(bottomRight), move(bottomLeft))
    }

    companion object {
        private const val MIN_AREA = 0.05f
        private const val MIN_EDGE = 0.03f
        private const val MIN_TURN = 1e-4f

        fun full() = CropQuad(CropPoint(0f, 0f), CropPoint(1f, 0f), CropPoint(1f, 1f), CropPoint(0f, 1f))
    }
}

data class ScannedPageItem(
    val id: String,
    val uri: Uri,
    val rotationDegrees: Int = 0,
    val filterMode: ScanFilterMode = ScanFilterMode.CLEAN,
    // 0..100: how strongly the active filter is applied (100 = full filter, 0 = unfiltered).
    val filterIntensityPercent: Int = 100,
    // 0..100: text-sharpness amount applied on top of the filter (0 = no sharpening).
    val sharpenPercent: Int = 0,
    // Applied first, before the rotation and the filter. Null = the whole image.
    val crop: CropQuad? = null,
    // The page edges were looked for and not found: the user should check the crop.
    val cropNeedsReview: Boolean = false
)

data class EditablePageSpec(
    val originalPageIndex: Int,
    val rotationDegrees: Int = 0,
    // Fraction (0f..0.4f) of the page's width/height to crop away from each edge,
    // applied in the page's final (post-rotation) orientation.
    val cropLeftPercent: Float = 0f,
    val cropTopPercent: Float = 0f,
    val cropRightPercent: Float = 0f,
    val cropBottomPercent: Float = 0f
) {
    val hasCrop: Boolean
        get() = cropLeftPercent > 0f || cropTopPercent > 0f || cropRightPercent > 0f || cropBottomPercent > 0f
}

data class NormalizedPoint(
    val x: Float,
    val y: Float,
    // Raw stylus/finger pressure at this point, ~0..1 on most devices (a plain finger touch
    // reports a constant 1f). Defaulted so code and already-saved strokes from before this
    // field existed keep working unchanged.
    val pressure: Float = 1f
)

data class InkStroke(
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val widthFraction: Float,
    val isHighlighter: Boolean
)

// Scales a stroke's base width by a point's pressure reading, shared by the live markup
// overlay (ReaderComponents.PageInkOverlay) and the baked PDF export (PdfEngine.exportAnnotatedPdf)
// so a pressure-sensitive stylus stroke looks the same in both. Clamped so the lightest touch
// never disappears and the heaviest press never balloons absurdly.
fun inkPressureWidthScale(pressure: Float): Float = (0.5f + pressure.coerceIn(0f, 1.5f) * 0.7f).coerceIn(0.5f, 1.6f)

object StrokeSerializer {
    fun serialize(strokes: List<InkStroke>): String {
        if (strokes.isEmpty()) return ""
        return strokes.joinToString(separator = "|") { stroke ->
            val pts = stroke.points.joinToString(separator = ";") { p ->
                "${"%.4f".format(java.util.Locale.US, p.x)},${"%.4f".format(java.util.Locale.US, p.y)},${"%.3f".format(java.util.Locale.US, p.pressure)}"
            }
            "${stroke.colorArgb}:${"%.5f".format(java.util.Locale.US, stroke.widthFraction)}:${if (stroke.isHighlighter) 1 else 0}:$pts"
        }
    }

    fun deserialize(raw: String): List<InkStroke> {
        if (raw.isBlank()) return emptyList()
        return raw.split("|").mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size < 4) return@mapNotNull null
            val color = parts[0].toIntOrNull() ?: return@mapNotNull null
            val width = parts[1].toFloatOrNull() ?: return@mapNotNull null
            val isHighlighter = parts[2] == "1"
            val points = parts[3].split(";").mapNotNull { pair ->
                // "x,y" (strokes saved before pressure was recorded) or "x,y,pressure".
                val xy = pair.split(",")
                if (xy.size < 2) return@mapNotNull null
                val x = xy[0].toFloatOrNull() ?: return@mapNotNull null
                val y = xy[1].toFloatOrNull() ?: return@mapNotNull null
                val pressure = xy.getOrNull(2)?.toFloatOrNull() ?: 1f
                NormalizedPoint(x, y, pressure)
            }
            if (points.isEmpty()) null else InkStroke(points, color, width, isHighlighter)
        }
    }
}

data class BookmarkWithDocument(
    val bookmarkId: Long,
    val documentId: Long,
    val documentTitle: String,
    val pageIndex: Int,
    val totalPages: Int,
    val label: String,
    val note: String,
    val createdAt: Long
)

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    val mb = kb / 1024.0
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}

enum class BatchOperation { COMPRESS, WATERMARK, TAG, RENAME }

enum class CompressionLevel(
    val label: String,
    val renderWidthPx: Int,
    val jpegQuality: Int
) {
    HIGH_QUALITY("High Quality", 1240, 82),
    BALANCED("Balanced", 960, 62),
    SMALLEST_FILE("Smallest File", 720, 42)
}

data class SignatureStampRequest(
    val targetPageIndex: Int,
    val applyToAllPages: Boolean,
    val signatureStrokes: List<InkStroke>,
    val centerXFraction: Float,
    val centerYFraction: Float,
    val widthFraction: Float,
    val textStamp: String,
    val includeDate: Boolean,
    val inkColorArgb: Int
)

data class StudyFlashcard(
    val front: String,
    val back: String,
    val hint: String = ""
)

data class StudyQuizQuestion(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)


enum class ScanOutputFormat { PDF, IMAGES }

data class ScanShare(val uris: List<Uri>, val mimeType: String)

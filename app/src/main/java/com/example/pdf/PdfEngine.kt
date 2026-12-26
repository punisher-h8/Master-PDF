package com.example.pdf

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.VisibleForTesting
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.example.data.CropQuad
import com.example.data.EditablePageSpec
import com.example.data.ExportImageFormat
import com.example.data.ImageFitMode
import com.example.data.InkStroke
import com.example.data.inkPressureWidthScale
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfDocumentEntity
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PdfInspectionResult(
    val title: String,
    val pageCount: Int,
    val fileSizeBytes: Long,
    val thumbnailPath: String?
)

object PdfEngine {

    private fun ensureDir(context: Context, name: String): File {
        return File(context.filesDir, name).apply { if (!exists()) mkdirs() }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_")
            .trim()
        return if (cleaned.isEmpty()) "Document_${System.currentTimeMillis()}" else cleaned
    }

    internal fun uniquePdfFile(context: Context, title: String): File {
        val dir = ensureDir(context, "pdfs")
        val base = sanitizeFileName(title)
        var candidate = File(dir, "$base.pdf")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$idx.pdf")
            idx++
        }
        return candidate
    }

    /**
     * A file for a document from the PC. The name is random and never comes from a title: a free name
     * found by [uniquePdfFile] can already be taken by an import that has not written it yet.
     */
    internal fun syncedPdfFile(context: Context): File =
        File(ensureDir(context, "pdfs"), "$SYNCED_FILE_PREFIX${UUID.randomUUID()}.pdf")

    private const val SYNCED_FILE_PREFIX = "pc-"

    fun createCameraCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera_scans").apply { if (!exists()) mkdirs() }
        val file = File(dir, "scan_${System.currentTimeMillis()}.jpg")
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    private const val IMPORT_MAX_SIDE = 3600
    private const val IMPORT_STALE_MS = 24L * 60 * 60 * 1000
    private const val IMPORT_SWEEP_EVERY_MS = 60L * 60 * 1000

    @Volatile
    private var lastImportSweepMs = 0L

    /**
     * Deletes files older than [olderThanMs] (including stray .tmp files) directly inside [dir].
     * Returns how many were deleted.
     */
    internal fun sweepStaleFiles(dir: File, olderThanMs: Long, now: Long = System.currentTimeMillis()): Int {
        var deleted = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && now - f.lastModified() > olderThanMs && f.delete()) deleted++
        }
        return deleted
    }

    /** Cheap, at most once an hour per process: clears old normalised imports and camera shots. */
    private fun sweepImportCaches(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastImportSweepMs < IMPORT_SWEEP_EVERY_MS) return
        lastImportSweepMs = now
        sweepStaleFiles(File(context.cacheDir, "scan_imports"), IMPORT_STALE_MS, now)
        sweepStaleFiles(File(context.cacheDir, "camera_scans"), IMPORT_STALE_MS, now)
    }

    @VisibleForTesting
    internal fun resetImportSweepForTest() {
        lastImportSweepMs = 0L
    }

    /** Draws a bitmap with transparency onto white (JPEG has no alpha). */
    private fun flattenOnWhite(source: Bitmap): Bitmap {
        if (!source.hasAlpha()) return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        source.recycle()
        return out
    }

    /**
     * Makes an image that enters the scanner upright once, so the preview (Coil honours EXIF)
     * and the export (BitmapFactory ignores it) agree. Returns [uri] itself when nothing needs
     * doing or on any failure; otherwise an EXIF-free JPEG in cacheDir/scan_imports.
     * [uriForFile] exists so tests can avoid FileProvider.
     */
    suspend fun normalizeImportedImage(
        context: Context,
        uri: Uri,
        @VisibleForTesting uriForFile: (File) -> Uri = {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
        }
    ): Uri = withContext(Dispatchers.IO) {
        var tmp: File? = null
        try {
            runCatching { sweepImportCaches(context) }
            val resolver = context.contentResolver
            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@withContext uri
            val longest = max(srcW, srcH)
            val needsRotation = orientation in 2..8
            if (!needsRotation && longest <= IMPORT_MAX_SIDE) return@withContext uri

            var sample = 1
            while (longest / (sample * 2) >= IMPORT_MAX_SIDE) sample *= 2
            val decoded = decodeWithOomRetry(context, uri, sample) ?: return@withContext uri
            val scale = min(1f, IMPORT_MAX_SIDE.toFloat() / max(decoded.width, decoded.height))
            var upright = uprightMatrixBitmap(decoded, orientation, scale)
            if (upright !== decoded) decoded.recycle()
            upright = flattenOnWhite(upright)

            val dir = File(context.cacheDir, "scan_imports").apply { if (!exists()) mkdirs() }
            val name = UUID.randomUUID().toString()
            val tmpFile = File(dir, "$name.tmp")
            tmp = tmpFile
            val target = File(dir, "$name.jpg")
            val written = try {
                FileOutputStream(tmpFile).use { upright.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            } finally {
                upright.recycle()
            }
            if (!written || !tmpFile.renameTo(target)) {
                tmpFile.delete()
                return@withContext uri
            }
            uriForFile(target)
        } catch (e: CancellationException) {
            tmp?.delete()
            throw e
        } catch (_: Exception) {
            tmp?.delete()
            uri
        } catch (_: OutOfMemoryError) {
            tmp?.delete()
            uri
        }
    }

    /** Decodes with [sample]; on OutOfMemoryError retries once with double the sample size. */
    private fun decodeWithOomRetry(context: Context, uri: Uri, sample: Int): Bitmap? {
        for (attempt in 0..1) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample shl attempt
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                return context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            } catch (e: OutOfMemoryError) {
                if (attempt == 1) return null
            }
        }
        return null
    }

    /** Rotates and/or mirrors [source] so it is upright for an EXIF orientation 1..8. */
    internal fun uprightFromExif(source: Bitmap, exifOrientation: Int): Bitmap =
        uprightMatrixBitmap(source, exifOrientation, 1f)

    private fun uprightMatrixBitmap(source: Bitmap, exifOrientation: Int, scale: Float): Bitmap {
        val m = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.setRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.setRotate(-90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(270f)
        }
        if (scale < 1f) m.postScale(scale, scale)
        if (m.isIdentity) return source
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    fun openFileDescriptor(
        context: Context,
        uriString: String,
        isLocalFile: Boolean
    ): ParcelFileDescriptor? {
        return try {
            if (isLocalFile) {
                val file = File(uriString)
                if (!file.exists()) return null
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } else {
                val uri = Uri.parse(uriString)
                context.contentResolver.openFileDescriptor(uri, "r")
            }
        } catch (_: Exception) {
            null
        }
    }

    fun queryDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) name = cursor.getString(idx)
                    }
                }
        } catch (_: Exception) {
        }
        return (name ?: uri.lastPathSegment ?: "Imported PDF")
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .ifBlank { "Imported PDF" }
    }

    // A SAF Uri can be backed by a cloud/virtual DocumentsProvider (e.g. a Google Drive file
    // that isn't cached locally). Reading from it is then a network call with no OS-enforced
    // timeout, so without this bound a slow/unreachable provider blocks this suspend function
    // forever, leaving the caller's "importing" busy state stuck. This is a real-device issue,
    // not a build-time one, so it can't be verified by a CI build alone.
    private const val IMPORT_READ_TIMEOUT_MS = 30_000L

    suspend fun importExternalPdfToLocal(context: Context, sourceUri: Uri): File? {
        val displayName = queryDisplayName(context, sourceUri)
        val outFile = uniquePdfFile(context, displayName)
        val input = try {
            context.contentResolver.openInputStream(sourceUri)
        } catch (_: Exception) {
            null
        } ?: return null
        val copied = coroutineScope {
            val copyJob = async(Dispatchers.IO) {
                try {
                    input.use { ins ->
                        FileOutputStream(outFile).use { output -> ins.copyTo(output) }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            }
            try {
                withTimeout(IMPORT_READ_TIMEOUT_MS) { copyJob.await() }
            } catch (_: TimeoutCancellationException) {
                // Closing the stream from here unblocks copyJob's still-running read() with an
                // IOException instead of leaving it (and the caller) hanging indefinitely.
                runCatching { input.close() }
                copyJob.cancel()
                false
            }
        }
        if (copied != true) {
            outFile.delete()
            return null
        }
        return if (outFile.length() == 0L) {
            outFile.delete()
            null
        } else {
            outFile
        }
    }

    fun inspectLocalPdf(context: Context, file: File, explicitTitle: String? = null): PdfInspectionResult? {
        val pfd = openFileDescriptor(context, file.absolutePath, isLocalFile = true) ?: return null
        return try {
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                val thumbPath = if (count > 0) {
                    renderThumbnail(context, renderer, file.nameWithoutExtension)
                } else null
                PdfInspectionResult(
                    title = explicitTitle ?: file.nameWithoutExtension,
                    pageCount = count,
                    fileSizeBytes = file.length(),
                    thumbnailPath = thumbPath
                )
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { pfd.close() }
        }
    }

    private fun renderThumbnail(context: Context, renderer: PdfRenderer, baseName: String): String? {
        return try {
            renderer.openPage(0).use { page ->
                val targetWidth = 420
                val scale = targetWidth.toFloat() / max(1, page.width)
                val targetHeight = (page.height * scale).toInt().coerceIn(220, 720)
                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                val thumbDir = ensureDir(context, "thumbnails")
                val thumbFile = File(thumbDir, "${baseName}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(thumbFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
                }
                bitmap.recycle()
                thumbFile.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    fun renderPageBitmap(
        renderer: PdfRenderer,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? {
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
        return try {
            renderer.openPage(pageIndex).use { page ->
                val safeWidth = targetWidthPx.coerceIn(240, 2400)
                val scale = safeWidth.toFloat() / max(1, page.width)
                val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(safeWidth, targetHeight, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Maps page image URIs returned by the ML Kit document scanner into editable scan pages,
     * preserving input order. Each page starts unrotated with the given filter.
     */
    fun mapScanPagesToItems(
        pageUris: List<Uri>,
        filterMode: ScanFilterMode,
        filterIntensityPercent: Int = 100,
        sharpenPercent: Int = 0
    ): List<ScannedPageItem> {
        return pageUris.map { uri ->
            ScannedPageItem(
                id = UUID.randomUUID().toString(),
                uri = uri,
                rotationDegrees = 0,
                filterMode = filterMode,
                filterIntensityPercent = filterIntensityPercent,
                sharpenPercent = sharpenPercent
            )
        }
    }

    /**
     * Real Document Scanner Image Filter Matrix (used both for live Compose preview and final PDF baking).
     */
    private fun contrastLift(contrast: Float, lift: Float): ColorMatrix {
        val translate = (-0.5f * contrast + 0.5f) * 255f + lift
        return ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    fun scanFilterColorMatrix(mode: ScanFilterMode): ColorMatrix {
        return when (mode) {
            ScanFilterMode.ORIGINAL -> ColorMatrix()
            ScanFilterMode.MAGIC_SCAN -> {
                // Boost contrast & brighten paper background while keeping ink crisp
                val contrast = 1.42f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 16f
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            ScanFilterMode.BLACK_WHITE -> {
                // Desaturate + high contrast monochrome scanner look
                val bw = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 2.35f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 22f
                val boost = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                bw.postConcat(boost)
                bw
            }
            ScanFilterMode.GRAYSCALE -> {
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 1.25f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 10f
                val boost = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                gray.postConcat(boost)
                gray
            }
            ScanFilterMode.WARM_ARCHIVE -> {
                ColorMatrix(
                    floatArrayOf(
                        1.18f, 0f, 0f, 0f, 4f,
                        0f, 1.12f, 0f, 0f, 2f,
                        0f, 0f, 0.96f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            ScanFilterMode.SHADOW_REMOVAL -> {
                // Mild contrast with a brightening lift so shadowed paper reads as white
                val contrast = 1.1f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 30f
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            // CLEAN and CLEAN_GRAY: thumbnails and the quick placeholder only. The real
            // illumination-flattening algorithm is applyCleanDocument.
            ScanFilterMode.CLEAN -> contrastLift(1.5f, 30f)
            ScanFilterMode.CLEAN_GRAY -> ColorMatrix().apply { setSaturation(0f) }
                .also { it.postConcat(contrastLift(1.5f, 20f)) }
            // NATURAL: thumbnails and the quick placeholder only (the real algorithm is
            // applyNaturalDocument): a mild contrast lift like MAGIC_SCAN, no saturation change.
            ScanFilterMode.NATURAL -> contrastLift(1.2f, 14f)
            ScanFilterMode.AUTO_ENHANCE -> {
                // Stronger contrast boost around mid-grey to approximate auto black/white points
                val contrast = 1.6f
                val translate = (-0.5f * contrast + 0.5f) * 255f
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
        }
    }

    /**
     * Lerps [matrix] toward the identity matrix by [intensityPercent] (0 = identity, 100 = the
     * full matrix). Used by the live preview to mirror the export-time filter-intensity slider.
     * Out-of-range values are clamped to 0..100.
     */
    fun lerpColorMatrix(matrix: ColorMatrix, intensityPercent: Int): ColorMatrix {
        val t = intensityPercent.coerceIn(0, 100) / 100f
        val identity = ColorMatrix().array
        val source = matrix.array
        return ColorMatrix(FloatArray(20) { i -> identity[i] * (1f - t) + source[i] * t })
    }

    /**
     * Local-adaptive black & white threshold, the sharper filter baked into the final PDF at
     * compile time (in addition to, not instead of, the live-preview `ColorMatrix` approximation
     * in [scanFilterColorMatrix]). Each pixel is compared against the mean grayscale value of a
     * `windowRadiusPx` window centered on it — clamped to the bitmap bounds at the edges/corners —
     * instead of one global threshold, so faint ink stays visible under uneven page lighting.
     *
     * A summed-area table (integral image) over grayscale intensities makes every pixel's local
     * mean an O(1) lookup instead of an O(width * height * windowRadiusPx^2) box-blur scan.
     *
     * The per-pixel threshold is `localMean - bias`, floored at 0, and a pixel is painted black
     * when its grayscale is at or below that threshold. Flooring at 0 (and comparing with `<=`
     * rather than strict `<`) is what keeps a perfectly uniform dark region resolving to black:
     * in a flat region grayscale equals the local mean exactly, so without the floor the
     * threshold would go negative and no pixel could ever be "at or below" it.
     *
     * @param windowRadiusPx half-width of the square window used for the local mean.
     * @param bias subtracted from the local mean before thresholding.
     */
    fun applyAdaptiveBlackWhiteThreshold(
        source: Bitmap,
        windowRadiusPx: Int = DEFAULT_ADAPTIVE_WINDOW_RADIUS_PX,
        bias: Int = DEFAULT_ADAPTIVE_BIAS
    ): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        return adaptiveBlackWhiteThresholdFromPixels(pixels, width, height, windowRadiusPx, bias)
    }

    private const val DEFAULT_ADAPTIVE_WINDOW_RADIUS_PX = 15
    private const val DEFAULT_ADAPTIVE_BIAS = 12

    /**
     * Core of [applyAdaptiveBlackWhiteThreshold], operating on an already-extracted pixel array.
     *
     * Memory note: for a large page (e.g. ~3300x4500), the naive version of this algorithm would
     * hold four full-size arrays live at once (source ARGB pixels, a separate grayscale IntArray,
     * the summed-area LongArray table, and a separate output IntArray), on top of whatever bitmaps
     * the caller is juggling. That's a lot of extra heap for what should be a lightweight filter.
     *
     * To cut peak memory, [pixels] is reused in place instead: pass 1 overwrites each ARGB entry
     * with its own grayscale value (the original color is never needed again), and pass 2
     * overwrites that same grayscale slot with the final BLACK/WHITE result (each slot's
     * grayscale is read exactly once, right before it's replaced, and the only other data pass 2
     * needs -- the local window sum -- comes from the separate `integral` table, never from a
     * neighboring slot of [pixels]). So only one full-size IntArray is ever live, instead of
     * three. The summed-area table itself must stay `Long`: for a ~3300x4500 page the table's
     * near-total-image cells sum up to roughly 255 * 14.85M =~ 3.79 billion, which overflows
     * Int.MAX_VALUE (~2.147 billion) and would silently corrupt the threshold on large pages.
     *
     * The caller passes ownership of [pixels] into this function and must not read or reuse it
     * afterward -- it ends up holding the same values as this function's returned Bitmap.
     */
    private fun adaptiveBlackWhiteThresholdFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        windowRadiusPx: Int,
        bias: Int
    ): Bitmap {
        // Pass 1: ARGB -> grayscale, in place.
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            pixels[i] = (r + g + b) / 3
        }

        val integral = buildIntegralTable(pixels, width, height)

        // Pass 2: compare each slot's own grayscale against its local threshold, then overwrite
        // that same slot with the BLACK/WHITE result. See the memory note above for why this is
        // safe to do in place.
        for (y in 0 until height) {
            for (x in 0 until width) {
                val localMean = windowMean(integral, width, height, x, y, windowRadiusPx)
                val threshold = (localMean - bias).coerceAtLeast(0.0)
                val index = y * width + x
                val grayHere = pixels[index]
                pixels[index] = if (grayHere <= threshold) Color.BLACK else Color.WHITE
            }
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    /**
     * Padded summed-area table over an already-grayscale [gray] array: integral[y][x] holds the
     * sum of gray[0 until y][0 until x], so any rectangle's sum is 4 lookups with no
     * special-casing at the table's own edges. Shared by [adaptiveBlackWhiteThresholdFromPixels]
     * and later per-pixel algorithms that need the same local-window technique.
     *
     * Must stay `Long`: for a ~3300x4500 page the table's near-total-image cells sum up to
     * roughly 255 * 14.85M =~ 3.79 billion, which overflows Int.MAX_VALUE (~2.147 billion) and
     * would silently corrupt the result on large pages.
     */
    private fun buildIntegralTable(gray: IntArray, width: Int, height: Int): LongArray {
        val stride = width + 1
        val integral = LongArray(stride * (height + 1))
        for (y in 0 until height) {
            var rowSum = 0L
            for (x in 0 until width) {
                rowSum += gray[y * width + x]
                integral[(y + 1) * stride + (x + 1)] = integral[y * stride + (x + 1)] + rowSum
            }
        }
        return integral
    }

    /**
     * The local mean of the [radiusPx]-radius square window centered on ([x], [y]), clamped to
     * the [width] x [height] bounds, computed from [integral] (as built by [buildIntegralTable]).
     */
    private fun windowMean(
        integral: LongArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        radiusPx: Int
    ): Double {
        val stride = width + 1
        val left = max(0, x - radiusPx)
        val right = min(width - 1, x + radiusPx)
        val top = max(0, y - radiusPx)
        val bottom = min(height - 1, y + radiusPx)
        val count = (right - left + 1) * (bottom - top + 1)
        // Inclusive pixel rectangle [left, right] x [top, bottom] via the padded table above.
        val windowSum = integral[(bottom + 1) * stride + (right + 1)] -
            integral[top * stride + (right + 1)] -
            integral[(bottom + 1) * stride + left] +
            integral[top * stride + left]
        return windowSum.toDouble() / count
    }

    /**
     * Shadow removal via flat-field correction: estimates each pixel's local background
     * brightness from a grayscale-only integral table, then divides the pixel's own color by
     * that estimate and rescales toward white (`factor = 255 / backgroundMean`). Unlike
     * [applyAdaptiveBlackWhiteThreshold], the original color is preserved -- each R/G/B channel
     * is scaled independently by the same per-pixel factor rather than being replaced with a
     * single BLACK/WHITE value.
     *
     * A separate grayscale [IntArray] (not the ARGB array) feeds [buildIntegralTable], since the
     * background estimate must be luminance-only while the output stays in color. The ARGB array
     * itself is safe to overwrite in place once the integral table is built: [windowMean] only
     * reads that independent table, never the ARGB array, so each slot can be read-then-
     * overwritten in any order without disturbing a neighboring pixel's calculation.
     *
     * @param backgroundRadiusDivisor controls the local background window size:
     *   `radiusPx = (min(width, height) / backgroundRadiusDivisor).coerceAtLeast(4)`. The
     *   `coerceAtLeast(4)` floor keeps the window from collapsing to a degenerate size on a very
     *   small bitmap (e.g. a 6x6 thumbnail), which would otherwise risk a zero-sized window.
     */
    fun applyShadowRemoval(
        source: Bitmap,
        backgroundRadiusDivisor: Int = DEFAULT_SHADOW_RADIUS_DIVISOR
    ): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val gray = IntArray(width * height)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
        }

        val integral = buildIntegralTable(gray, width, height)
        val radiusPx = (min(width, height) / backgroundRadiusDivisor).coerceAtLeast(4)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val backgroundMean = windowMean(integral, width, height, x, y, radiusPx)
                val factor = 255.0 / max(backgroundMean, 1.0)
                val p = pixels[index]
                val newR = (Color.red(p) * factor).toInt().coerceIn(0, 255)
                val newG = (Color.green(p) * factor).toInt().coerceIn(0, 255)
                val newB = (Color.blue(p) * factor).toInt().coerceIn(0, 255)
                pixels[index] = Color.argb(Color.alpha(p), newR, newG, newB)
            }
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    private const val DEFAULT_SHADOW_RADIUS_DIVISOR = 8

    /**
     * Auto-enhance via a global percentile-stretch (histogram-based contrast stretch): finds the
     * grayscale values at the [AUTO_ENHANCE_LOW_PERCENTILE] and [AUTO_ENHANCE_HIGH_PERCENTILE] of
     * the image's cumulative histogram and uses them as black/white points for a linear stretch.
     * Using the 1st/99th percentile rather than the raw min/max keeps a handful of rare
     * single-pixel outliers (e.g. a stray pure-black speck or a blown-out highlight) from
     * dominating the stretch the way a naive min/max stretch would be fooled by them.
     *
     * Pass 1 builds a 256-bucket histogram of each pixel's grayscale luminance
     * (`(r + g + b) / 3`) without mutating [pixels]. blackPoint/whitePoint are then read off the
     * histogram's cumulative counts -- the level at which the running total first reaches each
     * percentile of the total pixel count. If the image is near-uniform (`whitePoint <=
     * blackPoint`), the stretch is undefined, so a copy of [source] is returned unchanged
     * (degenerate guard) rather than dividing by zero or inverting colors.
     *
     * Otherwise pass 2 remaps every R/G/B channel of every pixel through the same linear
     * stretch, overwriting that pixel's own slot in place (safe: each slot is read once and
     * written once, no cross-pixel dependency).
     */
    fun applyAutoEnhance(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val totalPixels = width * height
        val histogram = IntArray(256)
        for (p in pixels) {
            val gray = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
            histogram[gray]++
        }

        val lowCount = totalPixels * AUTO_ENHANCE_LOW_PERCENTILE
        val highCount = totalPixels * AUTO_ENHANCE_HIGH_PERCENTILE

        var cumulative = 0
        var blackPoint = 0
        var whitePoint = 255
        var blackPointFound = false
        for (level in 0..255) {
            cumulative += histogram[level]
            if (!blackPointFound && cumulative >= lowCount) {
                blackPoint = level
                blackPointFound = true
            }
            if (cumulative >= highCount) {
                whitePoint = level
                break
            }
        }

        if (whitePoint <= blackPoint) {
            return source.copy(source.config ?: Bitmap.Config.ARGB_8888, true)
        }

        val range = whitePoint - blackPoint
        for (i in pixels.indices) {
            val p = pixels[i]
            val newR = ((Color.red(p) - blackPoint) * 255 / range).coerceIn(0, 255)
            val newG = ((Color.green(p) - blackPoint) * 255 / range).coerceIn(0, 255)
            val newB = ((Color.blue(p) - blackPoint) * 255 / range).coerceIn(0, 255)
            pixels[i] = Color.argb(Color.alpha(p), newR, newG, newB)
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    private const val AUTO_ENHANCE_LOW_PERCENTILE = 0.01
    private const val AUTO_ENHANCE_HIGH_PERCENTILE = 0.99

    /**
     * Blends [filtered] toward [original] by [intensityPercent] (100 = [filtered] unchanged,
     * 0 = [original] unchanged), the generic filter-intensity slider layered on top of whichever
     * filter/threshold step [processScannedBitmap] just produced. [intensityPercent] is clamped
     * defensively to 0..100 -- the UI's slider already clamps, but a future caller could pass an
     * out-of-range value.
     *
     * At `intensityPercent == 100`, [filtered] is returned directly, not a freshly-built copy --
     * an exact no-op, required by the regression bar (today's default
     * `filterIntensityPercent = 100` must produce pixel-identical output to pre-change code, not
     * an approximately-equal result). This is always safe: [filtered] is always a bitmap this
     * call's caller ([processScannedBitmap]) freshly allocated, never one aliased with a bitmap
     * some other owner might recycle.
     *
     * At `intensityPercent == 0`, an independent *copy* of [original] is returned instead of
     * [original] itself -- deliberately not the same object reference, unlike the 100% case.
     * [original] is [processScannedBitmap]'s `rotated` bitmap, which can itself be the exact same
     * object as its own `source` parameter (when there's no rotation) -- a bitmap owned and
     * recycled by `createScannedPdf` immediately after `processScannedBitmap` returns. Returning
     * that same reference here would hand the caller a bitmap that gets recycled out from under
     * it moments later. The regression bar only requires pixel-for-pixel equality at the default
     * 100% intensity, not reference equality at 0%, so this copy keeps the 0% test's pixel
     * assertions satisfied while avoiding that aliasing hazard.
     */
    internal fun blendTowardOriginal(original: Bitmap, filtered: Bitmap, intensityPercent: Int): Bitmap {
        val clamped = intensityPercent.coerceIn(0, 100)
        if (clamped == 100) return filtered
        if (clamped == 0) return original.copy(original.config ?: Bitmap.Config.ARGB_8888, true)

        val width = filtered.width
        val height = filtered.height
        val originalPixels = IntArray(width * height)
        val filteredPixels = IntArray(width * height)
        original.getPixels(originalPixels, 0, width, 0, 0, width, height)
        filtered.getPixels(filteredPixels, 0, width, 0, 0, width, height)

        val inverse = 100 - clamped
        for (i in filteredPixels.indices) {
            val o = originalPixels[i]
            val f = filteredPixels[i]
            val a = (Color.alpha(o) * inverse + Color.alpha(f) * clamped) / 100
            val r = (Color.red(o) * inverse + Color.red(f) * clamped) / 100
            val g = (Color.green(o) * inverse + Color.green(f) * clamped) / 100
            val b = (Color.blue(o) * inverse + Color.blue(f) * clamped) / 100
            filteredPixels[i] = Color.argb(a, r, g, b)
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(filteredPixels, 0, width, 0, 0, width, height)
        return result
    }

    /**
     * Unsharp-mask text sharpening: estimates each pixel's local blurred luminance from a
     * grayscale-only integral table (same [buildIntegralTable]/[windowMean] technique as the
     * other per-pixel filters), then pushes each pixel's own R/G/B channels away from that local
     * average by `amount * (ownLuma - blurredLuma)` -- the classic unsharp-mask delta. A hard edge
     * (one side much darker than the other) has a blurred luminance partway between the two
     * sides, so the delta has opposite sign on each side of the edge: the dark side gets pushed
     * darker, the light side gets pushed lighter, boosting local contrast right at the edge while
     * a flat region (where `ownLuma == blurredLuma` everywhere) gets a zero delta and stays flat.
     *
     * [sharpenPercent] is clamped defensively to 0..100 -- the UI's slider already clamps, but a
     * future caller could pass an out-of-range value. At `sharpenPercent == 0`, [source] is
     * returned directly, not a freshly-built copy -- an exact no-op, required by the regression
     * bar (today's default `sharpenPercent = 0` must produce pixel-identical output to pre-change
     * code, not an approximately-equal result).
     *
     * The ARGB [pixels] array is mutated in place once the independent grayscale [gray] array and
     * its [integral] table are built: [windowMean] only ever reads that separate table, never
     * [pixels] itself, so overwriting a slot of [pixels] right after computing its delta cannot
     * disturb any other pixel's calculation (same safety argument as the other per-pixel filters
     * above).
     */
    internal fun applySharpen(
        source: Bitmap,
        sharpenPercent: Int,
        maxAmount: Float = DEFAULT_SHARPEN_MAX_AMOUNT
    ): Bitmap {
        val clamped = sharpenPercent.coerceIn(0, 100)
        if (clamped == 0) return source

        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val gray = IntArray(width * height)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
        }

        val integral = buildIntegralTable(gray, width, height)
        val amount = (clamped / 100f) * maxAmount

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val blurredLuma = windowMean(integral, width, height, x, y, SHARPEN_RADIUS_PX)
                val delta = amount * (gray[index] - blurredLuma)
                val p = pixels[index]
                val newR = (Color.red(p) + delta).roundToInt().coerceIn(0, 255)
                val newG = (Color.green(p) + delta).roundToInt().coerceIn(0, 255)
                val newB = (Color.blue(p) + delta).roundToInt().coerceIn(0, 255)
                pixels[index] = Color.argb(Color.alpha(p), newR, newG, newB)
            }
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    private const val DEFAULT_SHARPEN_MAX_AMOUNT = 1.2f
    private const val SHARPEN_RADIUS_PX = 2

    /**
     * The one page pipeline of the export and the preview: [crop] first, then the rotation, then
     * the filter. A null or unusable [crop] keeps the whole image. The caller owns [source];
     * [recycleSourceWhenReplaced] lets this function free it as soon as a derived bitmap (the
     * cropped or the rotated copy) replaces it, and also when the filter result replaces an
     * unrotated page; the caller must then never use [source] again. This keeps the live
     * full-size bitmaps of a page at two or fewer in the Clean paths and in the older filters'
     * intensity-100 paths (the older filters' own internals, e.g. shadow removal's result
     * bitmap, still add one transient).
     */
    internal fun processScannedBitmap(
        source: Bitmap,
        rotationDegrees: Int,
        filterMode: ScanFilterMode,
        filterIntensityPercent: Int,
        sharpenPercent: Int,
        crop: CropQuad? = null,
        recycleSourceWhenReplaced: Boolean = false
    ): Bitmap {
        val cropped = if (crop != null && crop.isUsable()) warpToQuad(source, crop) else source
        if (cropped !== source && recycleSourceWhenReplaced) source.recycle()
        val rotated = if (rotationDegrees % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
        } else {
            cropped
        }
        // The warped copy is ours; without a rotation it lives on as `rotated` (freed below).
        if (cropped !== rotated && (cropped !== source || recycleSourceWhenReplaced)) cropped.recycle()
        val isClean = filterMode == ScanFilterMode.CLEAN || filterMode == ScanFilterMode.CLEAN_GRAY ||
            filterMode == ScanFilterMode.NATURAL
        // The clean filters (and Natural) need no drawn copy: they read `rotated` and write one
        // result (see processCleanStage for the bitmap count) and apply the intensity blend themselves.
        var output = if (filterMode == ScanFilterMode.NATURAL) {
            processNaturalStage(cropped, rotated, filterIntensityPercent)
        } else if (isClean) {
            processCleanStage(cropped, rotated, filterMode == ScanFilterMode.CLEAN, filterIntensityPercent)
        } else {
            Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(output)
        if (!isClean) canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            // SHADOW_REMOVAL, AUTO_ENHANCE, CLEAN and CLEAN_GRAY, like BLACK_WHITE, run their own real per-pixel
            // algorithm below instead of using the ColorMatrix tint as their actual visual
            // effect -- the tint is only a cheap approximation used for the live Compose
            // preview. Applying it here too would double up on top of the real algorithm, so
            // it's skipped for these modes exactly as it already is for ORIGINAL.
            if (filterMode != ScanFilterMode.ORIGINAL &&
                filterMode != ScanFilterMode.SHADOW_REMOVAL &&
                filterMode != ScanFilterMode.AUTO_ENHANCE &&
                filterMode != ScanFilterMode.CLEAN &&
                filterMode != ScanFilterMode.CLEAN_GRAY &&
                filterMode != ScanFilterMode.NATURAL
            ) {
                colorFilter = ColorMatrixColorFilter(scanFilterColorMatrix(filterMode))
            }
        }
        if (!isClean) canvas.drawBitmap(rotated, 0f, 0f, paint)
        // At 100 % the blend never reads the original, so the rotated copy (or the unrotated
        // source, when the caller allows it) is freed now: one full-size bitmap less during
        // the filter. Below 100 % it must stay for blendTowardOriginal.
        if (!isClean && filterIntensityPercent >= 100 && (rotated !== source || recycleSourceWhenReplaced)) {
            rotated.recycle()
        }
        if (isClean) {
            // Already done above (filter + intensity blend in place).
        } else if (filterMode == ScanFilterMode.BLACK_WHITE) {
            // Extract pixels and recycle `output` *before* the threshold helper allocates its
            // own result bitmap, so the pre-threshold and post-threshold bitmaps (each a full
            // ARGB_8888 copy of the page) are never both live in memory at the same time.
            //
            // `rotated` itself is NOT recycled here (unlike before this method grew the intensity
            // blend below): blendTowardOriginal still needs to read it as the "toward original"
            // bitmap once this BLACK_WHITE branch is done, so it must stay alive through this
            // whole threshold step.
            val w = output.width
            val h = output.height
            val pixels = IntArray(w * h)
            output.getPixels(pixels, 0, w, 0, 0, w, h)
            output.recycle()
            output = adaptiveBlackWhiteThresholdFromPixels(
                pixels, w, h, DEFAULT_ADAPTIVE_WINDOW_RADIUS_PX, DEFAULT_ADAPTIVE_BIAS
            )
        } else if (filterMode == ScanFilterMode.SHADOW_REMOVAL) {
            // Bake the real flat-field correction into the export, not just the preview tint.
            // applyShadowRemoval takes a Bitmap (not a pre-extracted pixel array, unlike
            // adaptiveBlackWhiteThresholdFromPixels above), so the pre-algorithm `output` can't
            // be recycled until after the call returns its own independent result bitmap; it is
            // then recycled immediately, following the same recycle-early discipline as the
            // BLACK_WHITE branch above.
            val preShadowRemoval = output
            output = applyShadowRemoval(output)
            if (preShadowRemoval !== output) preShadowRemoval.recycle()
        } else if (filterMode == ScanFilterMode.AUTO_ENHANCE) {
            // Same reasoning as the SHADOW_REMOVAL branch above: bake the real percentile-stretch
            // contrast enhancement into the export, not just the preview tint, then recycle the
            // pre-algorithm bitmap immediately.
            val preAutoEnhance = output
            output = applyAutoEnhance(output)
            if (preAutoEnhance !== output) preAutoEnhance.recycle()
        }
        val preBlend = output
        if (!isClean) {
            output = blendTowardOriginal(rotated, output, filterIntensityPercent)
            if (preBlend !== output) preBlend.recycle()
        }
        // Only now may `rotated` be recycled: nothing downstream reads it after this point.
        // `rotated === source` means the caller (createScannedPdf) owns `source`/`raw` and
        // already recycles it itself, so this function must never recycle it. The `rotated !==
        // output` check is a defensive invariant in the same spirit: blendTowardOriginal never
        // actually returns `rotated` itself as `output` (its 0% branch returns an independent
        // copy, precisely so this function's return value is never aliased with a bitmap the
        // caller owns and recycles elsewhere), but this guard keeps that true even if
        // blendTowardOriginal's implementation changes later.
        if ((rotated !== source || recycleSourceWhenReplaced) && rotated !== output) rotated.recycle()
        // Sharpening is the final export step, applied on top of whichever filter/intensity
        // result the pipeline produced above -- including ScanFilterMode.ORIGINAL, which skips
        // the color-filter step entirely but must still be sharpenable. applySharpen returns the
        // same object at sharpenPercent == 0 (its own no-op fast path), so the `!==` guard here
        // avoids a double-recycle of `output` in that case.
        val preSharpen = output
        val sharpened = applySharpen(preSharpen, sharpenPercent)
        if (preSharpen !== sharpened) preSharpen.recycle()
        return sharpened
    }

    fun createScannedPdf(
        context: Context,
        title: String,
        pages: List<ScannedPageItem>,
        pageSize: PageSizePreset
    ): File {
        val outFile = uniquePdfFile(context, title.ifBlank { "Scanned_Document" })
        val written = writeScannedPdf(context, pages, pageSize, outFile)
        check(written > 0) { "No readable pages" }
        return outFile
    }

    /** Renders every readable page into a PDF at [outFile]. Returns pages written; writes nothing when 0. */
    private fun writeScannedPdf(
        context: Context,
        pages: List<ScannedPageItem>,
        pageSize: PageSizePreset,
        outFile: File
    ): Int {
        val pdfDocument = PdfDocument()
        try {
            val pageWidth = pageSize.widthPt
            val pageHeight = pageSize.heightPt
            val margin = 24f

            val written = forEachProcessedScanPage(context, pages) { pageNumber, processed ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val availW = pageWidth - margin * 2
                val availH = pageHeight - margin * 2
                val imgRatio = processed.width.toFloat() / max(1, processed.height)
                val boxRatio = availW / availH

                val drawW: Float
                val drawH: Float
                if (imgRatio > boxRatio) {
                    drawW = availW
                    drawH = availW / imgRatio
                } else {
                    drawH = availH
                    drawW = availH * imgRatio
                }
                val left = (pageWidth - drawW) / 2f
                val top = (pageHeight - drawH) / 2f
                canvas.drawBitmap(
                    processed,
                    null,
                    RectF(left, top, left + drawW, top + drawH),
                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                )
                pdfDocument.finishPage(page)
            }
            if (written == 0) return 0
            FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
            return written
        } finally {
            // A failure mid-page leaves the page unfinished, which makes close() throw and
            // would mask the original exception.
            runCatching { pdfDocument.close() }
        }
    }

    internal fun scanImageFileName(title: String, pageNumber: Int): String {
        val base = if (title.isBlank()) "Scan" else sanitizeFileName(title)
        return "${base}_$pageNumber.jpg"
    }

    /**
     * Decodes and processes pages one at a time. Unreadable pages are skipped; [action] gets a
     * 1-based number counting readable pages only. The bitmap is recycled right after [action]
     * returns, so it must not be retained. Returns the number of pages processed.
     */
    internal fun forEachProcessedScanPage(
        context: Context,
        pages: List<ScannedPageItem>,
        action: (pageNumber: Int, bitmap: Bitmap) -> Unit
    ): Int {
        var count = 0
        for (item in pages) {
            // Out of memory on a huge page: retry once at half the decode size (crop and the
            // filters work in fractions, so the page looks the same, only coarser); if that
            // fails too, throw a plain exception so the callers' existing error path reports
            // a failed save instead of the app dying (and no page is silently dropped).
            val processed = try {
                renderScanPage(item) { decodeSampledBitmap(context, item.uri, 1650, 2250) }
            } catch (_: OutOfMemoryError) {
                try {
                    renderScanPage(item) { decodeSampledBitmap(context, item.uri, 825, 1125) }
                } catch (_: OutOfMemoryError) {
                    // No message: the screens then show their own translated one.
                    throw IllegalStateException()
                }
            } ?: continue
            try {
                action(count + 1, processed)
            } finally {
                processed.recycle()
            }
            count++
        }
        return count
    }

    fun exportScannedImagesToGallery(
        context: Context,
        title: String,
        pages: List<ScannedPageItem>,
        onImageSaved: (String) -> Unit = {},
        // Returns the key of the saved image, or null if it could not be saved.
        save: (Bitmap, String) -> String? = { bmp, name ->
            saveBitmapToGallery(context, bmp, name, "image/jpeg", Bitmap.CompressFormat.JPEG, 90)
        }
    ): Int {
        var saved = 0
        forEachProcessedScanPage(context, pages) { n, bmp ->
            val key = try {
                save(bmp, scanImageFileName(title, n))
            } catch (e: Exception) {
                null
            }
            if (key != null) {
                saved++
                onImageSaved(key)
            }
        }
        return saved
    }

    fun createScannedImageFilesForShare(
        context: Context,
        title: String,
        pages: List<ScannedPageItem>
    ): List<File> {
        val dir = File(context.cacheDir, "exported_images").apply { if (!exists()) mkdirs() }
        val files = mutableListOf<File>()
        forEachProcessedScanPage(context, pages) { n, bmp ->
            val file = File(dir, scanImageFileName(title, n))
            val ok = runCatching {
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }.getOrDefault(false)
            if (ok) files.add(file) else file.delete()
        }
        return files
    }

    fun createScannedPdfForShare(
        context: Context,
        title: String,
        pages: List<ScannedPageItem>,
        pageSize: PageSizePreset,
        // Seam for tests: Robolectric cannot run android.graphics.pdf.PdfDocument (it reports the
        // document as closed), so tests inject the page writer.
        writer: (File) -> Int = { writeScannedPdf(context, pages, pageSize, it) }
    ): File? {
        val dir = File(context.cacheDir, "shared_pdfs").apply { if (!exists()) mkdirs() }
        val base = if (title.isBlank()) "Scanned_Document" else sanitizeFileName(title)
        val outFile = File(dir, "$base.pdf")
        if (outFile.exists()) outFile.delete()
        return if (writer(outFile) > 0) outFile else null
    }

    fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /**
     * Rebuilds a PDF using reordered, rotated, or filtered pages from an existing PDF.
     */
    fun rebuildEditedPagesPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        pageSpecs: List<EditablePageSpec>
    ): File? {
        if (pageSpecs.isEmpty()) return null
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        try {
            PdfRenderer(pfd).use { renderer ->
                pageSpecs.forEachIndexed { idx, spec ->
                    if (spec.originalPageIndex !in 0 until renderer.pageCount) return@forEachIndexed
                    renderer.openPage(spec.originalPageIndex).use { srcPage ->
                        val srcW = srcPage.width.coerceAtLeast(100)
                        val srcH = srcPage.height.coerceAtLeast(100)
                        val bmp = Bitmap.createBitmap(
                            (srcW * 2).coerceAtMost(2000),
                            (srcH * 2).coerceAtMost(2800),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bmp).drawColor(Color.WHITE)
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val rot = ((spec.rotationDegrees % 360) + 360) % 360
                        val rotatedBmp = if (rot != 0) {
                            val m = Matrix().apply { postRotate(rot.toFloat()) }
                            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                                bmp.recycle()
                            }
                        } else bmp

                        val swap = rot == 90 || rot == 270
                        val rotatedW = if (swap) srcH else srcW
                        val rotatedH = if (swap) srcW else srcH

                        // Crop is expressed as a fraction of the page in its final (post-rotation)
                        // orientation. The bitmap is cropped in its own (2x-scaled) pixel space,
                        // but the output PDF page size must stay in the same point space as
                        // rotatedW/rotatedH, so the two are computed from the same fractions
                        // independently rather than derived from each other.
                        val leftFrac = spec.cropLeftPercent.coerceIn(0f, 0.45f)
                        val topFrac = spec.cropTopPercent.coerceIn(0f, 0.45f)
                        val rightFrac = spec.cropRightPercent.coerceIn(0f, 0.45f)
                        val bottomFrac = spec.cropBottomPercent.coerceIn(0f, 0.45f)
                        val cropLeftPx = (rotatedBmp.width * leftFrac).toInt()
                        val cropTopPx = (rotatedBmp.height * topFrac).toInt()
                        val croppedBmpW = (rotatedBmp.width * (1f - leftFrac - rightFrac)).toInt().coerceAtLeast(1)
                        val croppedBmpH = (rotatedBmp.height * (1f - topFrac - bottomFrac)).toInt().coerceAtLeast(1)
                        val finalBmp = if (spec.hasCrop) {
                            Bitmap.createBitmap(rotatedBmp, cropLeftPx, cropTopPx, croppedBmpW, croppedBmpH).also {
                                rotatedBmp.recycle()
                            }
                        } else rotatedBmp

                        val outW = if (spec.hasCrop) {
                            (rotatedW * (1f - leftFrac - rightFrac)).toInt().coerceAtLeast(1)
                        } else rotatedW
                        val outH = if (spec.hasCrop) {
                            (rotatedH * (1f - topFrac - bottomFrac)).toInt().coerceAtLeast(1)
                        } else rotatedH

                        val pageInfo = PdfDocument.PageInfo.Builder(outW, outH, idx + 1).create()
                        val destPage = outDoc.startPage(pageInfo)
                        destPage.canvas.drawBitmap(
                            finalBmp,
                            Rect(0, 0, finalBmp.width, finalBmp.height),
                            RectF(0f, 0f, outW.toFloat(), outH.toFloat()),
                            Paint(Paint.FILTER_BITMAP_FLAG)
                        )
                        outDoc.finishPage(destPage)
                        finalBmp.recycle()
                    }
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        val outFile = uniquePdfFile(context, title.ifBlank { "${sourceDoc.title}_Edited" })
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    /**
     * Applies a crisp diagonal watermark stamp across every page of a PDF.
     */
    fun applyWatermarkPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        watermarkText: String,
        colorArgb: Int,
        opacityFraction: Float
    ): File? {
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        val cleanMark = watermarkText.trim().ifBlank { "MASTER PDF" }
        try {
            PdfRenderer(pfd).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { srcPage ->
                        val w = srcPage.width.coerceAtLeast(100)
                        val h = srcPage.height.coerceAtLeast(100)
                        val bmp = Bitmap.createBitmap(
                            (w * 2).coerceAtMost(2000),
                            (h * 2).coerceAtMost(2800),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bmp).drawColor(Color.WHITE)
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val pageInfo = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
                        val destPage = outDoc.startPage(pageInfo)
                        val canvas = destPage.canvas
                        canvas.drawBitmap(
                            bmp,
                            Rect(0, 0, bmp.width, bmp.height),
                            RectF(0f, 0f, w.toFloat(), h.toFloat()),
                            Paint(Paint.FILTER_BITMAP_FLAG)
                        )
                        bmp.recycle()

                        val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = colorArgb
                            alpha = (opacityFraction.coerceIn(0.08f, 0.85f) * 255).toInt()
                            textSize = (w * 0.085f).coerceIn(28f, 72f)
                            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                            textAlign = Paint.Align.CENTER
                        }
                        canvas.save()
                        canvas.translate(w / 2f, h / 2f)
                        canvas.rotate(-35f)
                        canvas.drawText(cleanMark, 0f, 0f, stampPaint)
                        canvas.restore()

                        outDoc.finishPage(destPage)
                    }
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        val outFile = uniquePdfFile(context, title.ifBlank { "${sourceDoc.title}_Stamped" })
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    /**
     * Converts selected PDF pages into crisp PNG or JPEG images and saves them directly
     * to the device Pictures/Master PDF gallery using MediaStore (zero storage permissions on API 29+).
     */
    fun exportPdfToGalleryImages(
        context: Context,
        sourceDoc: PdfDocumentEntity,
        startPageOneBased: Int,
        endPageOneBased: Int,
        format: ExportImageFormat,
        onImageSaved: (String) -> Unit = {}
    ): Int {
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return 0
        var exportedCount = 0
        val baseName = sanitizeFileName(sourceDoc.title)
        val compressFormat = if (format == ExportImageFormat.PNG) {
            Bitmap.CompressFormat.PNG
        } else {
            Bitmap.CompressFormat.JPEG
        }
        try {
            PdfRenderer(pfd).use { renderer ->
                val startIdx = (startPageOneBased - 1).coerceIn(0, max(0, renderer.pageCount - 1))
                val endIdx = (endPageOneBased - 1).coerceIn(startIdx, max(0, renderer.pageCount - 1))
                for (i in startIdx..endIdx) {
                    val bmp = renderPageBitmap(renderer, i, 1600) ?: continue
                    val fileName = "${baseName}_p${i + 1}_${System.currentTimeMillis()}.${format.extension}"
                    val saved = saveBitmapToGallery(context, bmp, fileName, format.mimeType, compressFormat)
                    bmp.recycle()
                    if (saved != null) {
                        exportedCount++
                        onImageSaved(saved)
                    }
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        return exportedCount
    }

    /**
     * Returns what identifies the saved image from now on: its content URI on API 29+, its absolute
     * path before that. Null if it could not be saved.
     */
    private fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
        mimeType: String,
        compressFormat: Bitmap.CompressFormat,
        quality: Int = 92
    ): String? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Master PDF")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(compressFormat, quality, out)
            } ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri.toString()
            } else {
                imagePath(context, uri) ?: uri.toString()
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION") // DATA: only used before API 29, where it is the real path.
    private fun imagePath(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATA), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    fun createTextPdf(
        context: Context,
        title: String,
        subtitle: String,
        bodyText: String,
        paperStyle: PaperStyle,
        pageSize: PageSizePreset
    ): File {
        val pdfDocument = PdfDocument()
        val pageWidth = pageSize.widthPt
        val pageHeight = pageSize.heightPt
        val marginH = 54f
        val marginTop = 64f
        val marginBottom = 58f
        val contentWidth = (pageWidth - marginH * 2).toInt()

        val titleTypeface = when (paperStyle) {
            PaperStyle.EDITORIAL_CLASSIC, PaperStyle.WARM_IVORY -> Typeface.SERIF
            PaperStyle.CLEAN_MODERN, PaperStyle.GRID_NOTES -> Typeface.SANS_SERIF
        }
        val bodyTypeface = when (paperStyle) {
            PaperStyle.EDITORIAL_CLASSIC, PaperStyle.WARM_IVORY -> Typeface.SERIF
            PaperStyle.CLEAN_MODERN, PaperStyle.GRID_NOTES -> Typeface.SANS_SERIF
        }

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A1918")
            textSize = 24f
            typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#625F59")
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#242220")
            textSize = 11.5f
            typeface = bodyTypeface
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C83E2B")
            strokeWidth = 1.6f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8A847A")
            textSize = 9f
            typeface = Typeface.MONOSPACE
        }

        val normalizedText = bodyText.ifBlank { " " }
        val fullLayout = StaticLayout.Builder
            .obtain(normalizedText, 0, normalizedText.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(5f, 1.15f)
            .setIncludePad(true)
            .build()

        val safeTitle = title.ifBlank { "Untitled Document" }
        val titleLayout = StaticLayout.Builder
            .obtain(safeTitle, 0, safeTitle.length, titlePaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.1f)
            .build()

        val dateStamp = SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date())
        val metaLine = if (subtitle.isNotBlank()) "$subtitle  •  $dateStamp" else dateStamp

        var currentLine = 0
        var pageNumber = 1
        val totalLines = max(1, fullLayout.lineCount)

        while (currentLine < totalLines || pageNumber == 1) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas

            drawPaperBackdrop(canvas, pageWidth, pageHeight, paperStyle)

            var cursorY = marginTop
            if (pageNumber == 1) {
                canvas.drawRect(marginH, cursorY - 14f, marginH + 36f, cursorY - 11f, accentPaint)
                canvas.save()
                canvas.translate(marginH, cursorY)
                titleLayout.draw(canvas)
                canvas.restore()
                cursorY += titleLayout.height + 10f

                canvas.drawText(metaLine, marginH, cursorY, subtitlePaint)
                cursorY += 14f

                val rulePaint = Paint().apply {
                    color = Color.parseColor("#D6CFC4")
                    strokeWidth = 0.8f
                }
                canvas.drawLine(marginH, cursorY, pageWidth - marginH, cursorY, rulePaint)
                cursorY += 22f
            } else {
                canvas.drawText(safeTitle.take(48), marginH, marginTop - 22f, footerPaint)
                val rulePaint = Paint().apply {
                    color = Color.parseColor("#E3DDD3")
                    strokeWidth = 0.6f
                }
                canvas.drawLine(marginH, marginTop - 14f, pageWidth - marginH, marginTop - 14f, rulePaint)
                cursorY = marginTop + 4f
            }

            val maxContentY = pageHeight - marginBottom
            while (currentLine < fullLayout.lineCount) {
                val lineHeight = (fullLayout.getLineBottom(currentLine) - fullLayout.getLineTop(currentLine)).toFloat()
                if (cursorY + lineHeight > maxContentY && currentLine > 0) break
                val start = fullLayout.getLineStart(currentLine)
                val end = fullLayout.getLineEnd(currentLine)
                val lineText = normalizedText.substring(start, end).trimEnd('\n')
                val baseline = cursorY + (fullLayout.getLineBaseline(currentLine) - fullLayout.getLineTop(currentLine))
                canvas.drawText(lineText, marginH, baseline, bodyPaint)
                cursorY += lineHeight
                currentLine++
            }

            val footerText = "MASTER PDF  •  PAGE %02d".format(Locale.US, pageNumber)
            val footerWidth = footerPaint.measureText(footerText)
            canvas.drawText(footerText, pageWidth - marginH - footerWidth, pageHeight - 28f, footerPaint)

            pdfDocument.finishPage(page)
            pageNumber++
            if (currentLine >= fullLayout.lineCount) break
        }

        val outFile = uniquePdfFile(context, safeTitle)
        FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
        pdfDocument.close()
        return outFile
    }

    private fun drawPaperBackdrop(canvas: Canvas, width: Int, height: Int, paperStyle: PaperStyle) {
        when (paperStyle) {
            PaperStyle.EDITORIAL_CLASSIC, PaperStyle.CLEAN_MODERN -> canvas.drawColor(Color.WHITE)
            PaperStyle.WARM_IVORY -> {
                canvas.drawColor(Color.parseColor("#FAF6EE"))
                val borderPaint = Paint().apply {
                    color = Color.parseColor("#E2D9C8")
                    style = Paint.Style.STROKE
                    strokeWidth = 1f
                }
                canvas.drawRect(24f, 24f, width - 24f, height - 24f, borderPaint)
            }
            PaperStyle.GRID_NOTES -> {
                canvas.drawColor(Color.parseColor("#FCFBFA"))
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#DCD7CE")
                }
                var y = 36f
                while (y < height - 36f) {
                    var x = 36f
                    while (x < width - 36f) {
                        canvas.drawCircle(x, y, 0.9f, dotPaint)
                        x += 20f
                    }
                    y += 20f
                }
            }
        }
    }

    fun createImagesPdf(
        context: Context,
        title: String,
        imageUris: List<Uri>,
        pageSize: PageSizePreset,
        fitMode: ImageFitMode
    ): File {
        val pdfDocument = PdfDocument()
        val pageWidth = pageSize.widthPt
        val pageHeight = pageSize.heightPt
        val margin = if (fitMode == ImageFitMode.FIT_MARGIN) 36f else 0f

        var pageNumber = 1
        for (uri in imageUris) {
            val bitmap = decodeSampledBitmap(context, uri, 1600, 2200) ?: continue
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            val availW = pageWidth - margin * 2
            val availH = pageHeight - margin * 2
            val imgRatio = bitmap.width.toFloat() / max(1, bitmap.height)
            val boxRatio = availW / availH

            val drawW: Float
            val drawH: Float
            if (imgRatio > boxRatio) {
                drawW = availW
                drawH = availW / imgRatio
            } else {
                drawH = availH
                drawW = availH * imgRatio
            }
            val left = (pageWidth - drawW) / 2f
            val top = (pageHeight - drawH) / 2f
            canvas.drawBitmap(
                bitmap,
                null,
                RectF(left, top, left + drawW, top + drawH),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            )
            pdfDocument.finishPage(page)
            bitmap.recycle()
            pageNumber++
        }

        val outFile = uniquePdfFile(context, title.ifBlank { "Photo_Folio" })
        FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
        pdfDocument.close()
        return outFile
    }

    /**
     * Decodes [uri] sampled down by powers of two. A source with an alpha channel (a PNG or WebP
     * with transparent pixels) is flattened onto white here, the one place that decodes for the
     * export and the preview: transparent pixels are stored as (0,0,0,0) and the Clean filters
     * read raw pixels, so without this they came out black.
     */
    internal fun decodeSampledBitmap(context: Context, uri: Uri, reqWidth: Int, reqHeight: Int): Bitmap? =
        decodeWithSampleRule(context, uri) { w, h ->
            var inSampleSize = 1
            if (h > reqHeight || w > reqWidth) {
                val halfH = h / 2
                val halfW = w / 2
                while (halfH / inSampleSize >= reqHeight && halfW / inSampleSize >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            inSampleSize
        }

    private fun decodeWithSampleRule(context: Context, uri: Uri, sampleFor: (Int, Int) -> Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            decoded?.let { flattenOnWhite(it) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decode for the editor preview, longest side at most [maxSide] (null if unreadable). The
     * sample size is the largest power of two that keeps the longest side at 70 % of [maxSide]
     * or more, so a 2000 px photo is not decoded just to be shown at 1400; the result is then
     * scaled down exactly if it is still above [maxSide]. Smaller sources are never enlarged.
     */
    internal fun decodePreviewSource(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val decoded = decodeWithSampleRule(context, uri) { w, h ->
            val longest = maxOf(w, h)
            var sample = 1
            while (longest / (sample * 2) >= maxSide * 0.7f) sample *= 2
            sample
        } ?: return null
        val longest = maxOf(decoded.width, decoded.height)
        if (longest <= maxSide) return decoded
        val scale = maxSide.toFloat() / longest
        val w = (decoded.width * scale).roundToInt().coerceAtLeast(1)
        val h = (decoded.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /**
     * The one sequence that turns a page into its final pixels, shared by the export
     * ([forEachProcessedScanPage]) and the editor preview ([renderScanPreview]): decode (which
     * flattens alpha onto white) -> crop -> rotation -> filter. Only [decode] differs (the size
     * rule). Returns null if the page cannot be read; the decoded source is recycled here.
     */
    internal fun renderScanPage(
        item: ScannedPageItem,
        checkpoint: () -> Unit = {},
        decode: () -> Bitmap?
    ): Bitmap? {
        val raw = decode() ?: return null
        try {
            checkpoint() // throws if the caller was cancelled: stop before the heavy stages
        } catch (t: Throwable) {
            raw.recycle()
            throw t
        }
        val processed = processScannedBitmap(
            raw, item.rotationDegrees, item.filterMode, item.filterIntensityPercent, item.sharpenPercent,
            item.crop, recycleSourceWhenReplaced = true
        )
        if (processed !== raw) raw.recycle()
        return processed
    }

    /**
     * The editor's big preview: the same pipeline as the export on a small decode of the page.
     * Rotation is applied inside it, so callers must not rotate the result. Blocking; call off
     * the main thread. Null if the image cannot be read.
     */
    fun renderScanPreview(
        context: Context,
        item: ScannedPageItem,
        maxSide: Int = 1400,
        checkpoint: () -> Unit = {}
    ): Bitmap? =
        renderScanPage(item, checkpoint) { decodePreviewSource(context, item.uri, maxSide) }

    fun mergePdfs(
        context: Context,
        title: String,
        documents: List<PdfDocumentEntity>
    ): File {
        val outDoc = PdfDocument()
        var outPageNum = 1
        for (doc in documents) {
            val pfd = openFileDescriptor(context, doc.uriString, doc.isLocalFile) ?: continue
            try {
                PdfRenderer(pfd).use { renderer ->
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { srcPage ->
                            val w = srcPage.width.coerceAtLeast(100)
                            val h = srcPage.height.coerceAtLeast(100)
                            val bmp = Bitmap.createBitmap(
                                (w * 2).coerceAtMost(2000),
                                (h * 2).coerceAtMost(2800),
                                Bitmap.Config.ARGB_8888
                            )
                            Canvas(bmp).drawColor(Color.WHITE)
                            srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            val pageInfo = PdfDocument.PageInfo.Builder(w, h, outPageNum).create()
                            val destPage = outDoc.startPage(pageInfo)
                            destPage.canvas.drawBitmap(
                                bmp,
                                Rect(0, 0, bmp.width, bmp.height),
                                RectF(0f, 0f, w.toFloat(), h.toFloat()),
                                Paint(Paint.FILTER_BITMAP_FLAG)
                            )
                            outDoc.finishPage(destPage)
                            bmp.recycle()
                            outPageNum++
                        }
                    }
                }
            } finally {
                runCatching { pfd.close() }
            }
        }
        val outFile = uniquePdfFile(context, title.ifBlank { "Merged_Master_PDF" })
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    fun extractPageRange(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        startPageOneBased: Int,
        endPageOneBased: Int
    ): File? {
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        var outPageNum = 1
        try {
            PdfRenderer(pfd).use { renderer ->
                val startIdx = (startPageOneBased - 1).coerceIn(0, max(0, renderer.pageCount - 1))
                val endIdx = (endPageOneBased - 1).coerceIn(startIdx, max(0, renderer.pageCount - 1))
                for (i in startIdx..endIdx) {
                    renderer.openPage(i).use { srcPage ->
                        val w = srcPage.width.coerceAtLeast(100)
                        val h = srcPage.height.coerceAtLeast(100)
                        val bmp = Bitmap.createBitmap(
                            (w * 2).coerceAtMost(2000),
                            (h * 2).coerceAtMost(2800),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bmp).drawColor(Color.WHITE)
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val pageInfo = PdfDocument.PageInfo.Builder(w, h, outPageNum).create()
                        val destPage = outDoc.startPage(pageInfo)
                        destPage.canvas.drawBitmap(
                            bmp,
                            Rect(0, 0, bmp.width, bmp.height),
                            RectF(0f, 0f, w.toFloat(), h.toFloat()),
                            Paint(Paint.FILTER_BITMAP_FLAG)
                        )
                        outDoc.finishPage(destPage)
                        bmp.recycle()
                        outPageNum++
                    }
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        val outFile = uniquePdfFile(context, title.ifBlank { "${sourceDoc.title}_p${startPageOneBased}-${endPageOneBased}" })
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    /**
     * "N-up" layout: lays out [pagesPerSheet] source pages (2, 4, 6 or 9) in a grid on each
     * output sheet, e.g. 4 pages on 1 for compact printing/reading.
     */
    fun createNUpPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        pagesPerSheet: Int,
        pageSize: PageSizePreset = PageSizePreset.A4
    ): File? {
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        val outWidth = pageSize.widthPt
        val outHeight = pageSize.heightPt
        val (cols, rows) = when (pagesPerSheet) {
            2 -> 1 to 2
            6 -> 2 to 3
            9 -> 3 to 3
            else -> 2 to 2
        }
        val margin = 18f
        val gap = 6f
        val cellWidth = (outWidth - margin * 2 - gap * (cols - 1)) / cols
        val cellHeight = (outHeight - margin * 2 - gap * (rows - 1)) / rows
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D8D2C7")
            style = Paint.Style.STROKE
            strokeWidth = 0.6f
        }
        var outPageNum = 1
        try {
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                var srcIdx = 0
                while (srcIdx < total) {
                    val pageInfo = PdfDocument.PageInfo.Builder(outWidth, outHeight, outPageNum).create()
                    val destPage = outDoc.startPage(pageInfo)
                    val canvas = destPage.canvas
                    canvas.drawColor(Color.WHITE)

                    var slot = 0
                    while (slot < pagesPerSheet && srcIdx < total) {
                        val row = slot / cols
                        val col = slot % cols
                        val cellLeft = margin + col * (cellWidth + gap)
                        val cellTop = margin + row * (cellHeight + gap)

                        renderer.openPage(srcIdx).use { srcPage ->
                            val srcW = srcPage.width.coerceAtLeast(1)
                            val srcH = srcPage.height.coerceAtLeast(1)
                            val scale = min(cellWidth / srcW, cellHeight / srcH)
                            val drawW = srcW * scale
                            val drawH = srcH * scale
                            val offsetX = cellLeft + (cellWidth - drawW) / 2f
                            val offsetY = cellTop + (cellHeight - drawH) / 2f

                            val bmpW = (srcW * 2).coerceAtMost(1600)
                            val bmpH = (srcH * 2).coerceAtMost(1600)
                            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            canvas.drawBitmap(
                                bmp,
                                Rect(0, 0, bmp.width, bmp.height),
                                RectF(offsetX, offsetY, offsetX + drawW, offsetY + drawH),
                                Paint(Paint.FILTER_BITMAP_FLAG)
                            )
                            canvas.drawRect(cellLeft, cellTop, cellLeft + cellWidth, cellTop + cellHeight, borderPaint)
                            bmp.recycle()
                        }
                        srcIdx++
                        slot++
                    }
                    outDoc.finishPage(destPage)
                    outPageNum++
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        val outFile = uniquePdfFile(context, title.ifBlank { "${sourceDoc.title}_${pagesPerSheet}up" })
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    fun exportAnnotatedPdf(
        context: Context,
        sourceDoc: PdfDocumentEntity,
        strokesByPage: Map<Int, List<InkStroke>>,
        destination: File? = null
    ): File? {
        val pfd = openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        try {
            PdfRenderer(pfd).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { srcPage ->
                        val w = srcPage.width.coerceAtLeast(100)
                        val h = srcPage.height.coerceAtLeast(100)
                        val bmp = Bitmap.createBitmap(
                            (w * 2).coerceAtMost(2000),
                            (h * 2).coerceAtMost(2800),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bmp).drawColor(Color.WHITE)
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val pageInfo = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
                        val destPage = outDoc.startPage(pageInfo)
                        val canvas = destPage.canvas
                        canvas.drawBitmap(
                            bmp,
                            Rect(0, 0, bmp.width, bmp.height),
                            RectF(0f, 0f, w.toFloat(), h.toFloat()),
                            Paint(Paint.FILTER_BITMAP_FLAG)
                        )
                        bmp.recycle()

                        val pageStrokes = strokesByPage[i].orEmpty()
                        for (stroke in pageStrokes) {
                            if (stroke.points.isEmpty()) continue
                            val baseWidth = (stroke.widthFraction * w).coerceAtLeast(1.5f)
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = stroke.colorArgb
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                            }
                            if (stroke.points.size == 1) {
                                val pt = stroke.points.first()
                                paint.style = Paint.Style.FILL
                                canvas.drawCircle(pt.x * w, pt.y * h, (baseWidth * inkPressureWidthScale(pt.pressure)) / 2f, paint)
                            } else {
                                // Drawn as separate round-capped segments (not one constant-width
                                // Path) so pressure-sensitive strokes taper/thicken in the exported
                                // PDF the same way they do live in PageInkOverlay.
                                paint.style = Paint.Style.STROKE
                                for (idx in 1 until stroke.points.size) {
                                    val from = stroke.points[idx - 1]
                                    val to = stroke.points[idx]
                                    paint.strokeWidth = (baseWidth * inkPressureWidthScale(to.pressure)).coerceAtLeast(1f)
                                    canvas.drawLine(from.x * w, from.y * h, to.x * w, to.y * h, paint)
                                }
                            }
                        }
                        outDoc.finishPage(destPage)
                    }
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
        val outFile = destination ?: uniquePdfFile(context, "${sourceDoc.title}_Annotated")
        FileOutputStream(outFile).use { outDoc.writeTo(it) }
        outDoc.close()
        return outFile
    }

    fun exportDocumentToUri(context: Context, doc: PdfDocumentEntity, destUri: Uri): Boolean {
        return try {
            val input = if (doc.isLocalFile) {
                File(doc.uriString).inputStream()
            } else {
                context.contentResolver.openInputStream(Uri.parse(doc.uriString))
            } ?: return false
            input.use { src ->
                context.contentResolver.openOutputStream(destUri)?.use { dst ->
                    src.copyTo(dst)
                } ?: return false
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** The name an app that receives [doc] sees: the stored one, unless that means nothing to the user. */
    internal fun sharedFileName(doc: PdfDocumentEntity): String {
        val stored = File(doc.uriString).name
        return if (stored.startsWith(SYNCED_FILE_PREFIX)) "${sanitizeFileName(doc.title)}.pdf" else stored
    }

    fun getShareableUri(context: Context, doc: PdfDocumentEntity): Uri? {
        return try {
            val authority = "${context.packageName}.fileprovider"
            if (doc.isLocalFile) {
                val file = File(doc.uriString)
                if (!file.exists()) return null
                FileProvider.getUriForFile(context, authority, file, sharedFileName(doc))
            } else {
                val cacheDir = File(context.cacheDir, "shared_pdfs").apply { if (!exists()) mkdirs() }
                val tempFile = File(cacheDir, "${sanitizeFileName(doc.title)}.pdf")
                context.contentResolver.openInputStream(Uri.parse(doc.uriString))?.use { src ->
                    FileOutputStream(tempFile).use { dst -> src.copyTo(dst) }
                } ?: return null
                FileProvider.getUriForFile(context, authority, tempFile)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun generateStarterGuidePdf(context: Context): File {
        val pdfDocument = PdfDocument()
        val w = PageSizePreset.A4.widthPt
        val h = PageSizePreset.A4.heightPt

        val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val serifRegular = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val sansRegular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val mono = Typeface.MONOSPACE

        val vermilion = Color.parseColor("#C83E2B")
        val ink = Color.parseColor("#1A1918")
        val muted = Color.parseColor("#5D5953")
        val teal = Color.parseColor("#235B66")

        // Page 1
        run {
            val page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
            val c = page.canvas
            c.drawColor(Color.parseColor("#FAF8F4"))
            c.drawRect(0f, 0f, 18f, h.toFloat(), Paint().apply { color = vermilion })
            c.drawRect(56f, 56f, w - 56f, h - 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E6E0D6")
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
            })
            c.drawText("MASTER PDF  •  STUDIO EDITION", 88f, 132f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = vermilion; textSize = 11f; typeface = mono
            })
            c.drawText("Master PDF", 88f, 198f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink; textSize = 44f; typeface = serifBold
            })
            c.drawText("Read • Scan • Edit • Convert • Cloud Sync", 88f, 234f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted; textSize = 15.5f; typeface = serifRegular
            })
            c.drawRect(88f, 256f, 152f, 259f, Paint().apply { color = vermilion })

            c.drawRoundRect(88f, 296f, w - 88f, 580f, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            c.drawRoundRect(88f, 296f, w - 88f, 580f, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D6CFC4"); style = Paint.Style.STROKE; strokeWidth = 1f
            })
            c.drawRoundRect(116f, 326f, 272f, 350f, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = teal })
            c.drawText("ALL-IN-ONE TOOLKIT", 130f, 342f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textSize = 9.5f; typeface = mono
            })

            val items = listOf(
                "01  Camera & Photo Scanner" to "Capture documents or import images with Magic Scan & B&W filters.",
                "02  Read & Markup" to "Daylight, Sepia, Night Ink modes, bookmarks & ink pen/highlighter.",
                "03  Edit, Watermark & Convert" to "Reorder/rotate pages, add watermarks, merge, split & export to images.",
                "04  Google Account Cloud Sync" to "All your edited projects & notes stay linked to your Google account."
            )
            var y = 388f
            val itemTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = 12.5f; typeface = sansBold }
            val itemBody = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted; textSize = 10f; typeface = sansRegular }
            items.forEach { (head, desc) ->
                c.drawText(head, 116f, y, itemTitle)
                c.drawText(desc, 116f, y + 16f, itemBody)
                y += 45f
            }

            c.drawText("01 / 02", w - 134f, h - 88f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted; textSize = 9.5f; typeface = mono
            })
            pdfDocument.finishPage(page)
        }

        // Page 2
        run {
            val page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(w, h, 2).create())
            val c = page.canvas
            c.drawColor(Color.WHITE)
            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted; textSize = 9f; typeface = mono }
            c.drawText("MASTER PDF  •  QUICK START & MARKUP PAD", 56f, 48f, headerPaint)
            c.drawLine(56f, 58f, w - 56f, 58f, Paint().apply { color = Color.parseColor("#E6E0D6") })

            c.drawText("Try Editing This Document", 56f, 108f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink; textSize = 24f; typeface = serifBold
            })
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2A2825"); textSize = 12f; typeface = serifRegular
            }
            val para = "Use the bottom reader dock to jump between pages, switch reading themes (Daylight / Sepia / Night Ink), bookmark key pages, or tap Markup to sketch with Crimson Pen or Amber Highlighter.\n\nVisit the Tools tab to rotate or reorder pages in this PDF, stamp a custom watermark, convert pages into PNG/JPEG images, or scan paper documents directly with your camera."
            val layout = StaticLayout.Builder.obtain(para, 0, para.length, bodyPaint, w - 112)
                .setLineSpacing(5f, 1.18f).build()
            c.save()
            c.translate(56f, 128f)
            layout.draw(c)
            c.restore()

            val boxTop = 340f
            c.drawRoundRect(56f, boxTop, w - 56f, boxTop + 340f, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C7BFB3"); style = Paint.Style.STROKE; strokeWidth = 1f
            })
            c.drawText("SIGNATURE / MARKUP PRACTICE AREA", 76f, boxTop + 28f, headerPaint)
            c.drawText("02 / 02", w - 102f, h - 34f, headerPaint)
            pdfDocument.finishPage(page)
        }

        val outFile = uniquePdfFile(context, "Master PDF Guide")
        FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
        pdfDocument.close()
        return outFile
    }
}

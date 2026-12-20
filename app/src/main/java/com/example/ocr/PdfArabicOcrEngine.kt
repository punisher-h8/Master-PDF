package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.example.data.PdfDocumentEntity
import com.example.pdf.PdfEngine
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

// Same per-document page cap and render scale as the Latin (ML Kit) OCR path, for consistency.
private const val MAX_OCR_PAGES = 20
private const val OCR_RENDER_SCALE = 2

private const val ARABIC_LANGUAGE_CODE = "ara"

// The official, community-maintained "fast" trained-data set for Tesseract 4/5 — a few MB,
// much smaller than the "best" (accuracy-tuned) set, which is a better fit for a one-time
// in-app download. Pin to a specific release-less "main" ref isn't ideal for reproducibility,
// but tessdata_fast's ara.traineddata is stable and rarely changes.
private const val TRAINEDDATA_BASE_URL =
    "https://github.com/tesseract-ocr/tessdata_fast/raw/main/"

// Arabic documents often mix in English words, numbers and names, and users read English
// PDFs with the app in Arabic too, so recognize both scripts in one pass.
private val OCR_LANGUAGES = listOf(ARABIC_LANGUAGE_CODE, "eng")

/**
 * OCR for Arabic-script scans, using Tesseract (via Tesseract4Android) instead of ML Kit —
 * ML Kit's on-device text recognizer does not support Arabic at all (see [ocrExtractText]).
 *
 * Tesseract needs its language data file under `<dataDir>/tessdata/<lang>.traineddata`. That
 * file isn't bundled with the app (it's several MB and changes independently of app releases),
 * so it's downloaded once on first use and cached in app-private storage; later calls reuse it
 * with no network access.
 */
object PdfArabicOcrEngine {

    private fun tessDataDir(context: Context): File =
        File(context.filesDir, "tessdata").apply { if (!exists()) mkdirs() }

    private fun trainedDataFile(context: Context, language: String = ARABIC_LANGUAGE_CODE): File =
        File(tessDataDir(context), "$language.traineddata")

    /** True once the Arabic trained-data file is present locally (no network needed after this). */
    fun isArabicDataReady(context: Context): Boolean = OCR_LANGUAGES.all { trainedDataFile(context, it).exists() }

    /** Downloads every OCR trained-data file that isn't already cached. Needs network access. */
    private suspend fun ensureArabicTrainedData(context: Context): Boolean =
        OCR_LANGUAGES.all { ensureTrainedData(context, it) }

    /** Downloads one trained-data file if it isn't already cached. Needs network access. */
    private suspend fun ensureTrainedData(context: Context, language: String): Boolean = withContext(Dispatchers.IO) {
        val file = trainedDataFile(context, language)
        if (file.exists() && file.length() > 0L) return@withContext true
        try {
            val connection = URL("$TRAINEDDATA_BASE_URL$language.traineddata").openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.connect()
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                return@withContext false
            }
            val tempFile = File(file.parentFile, "${file.name}.part")
            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            }
            connection.disconnect()
            if (tempFile.length() == 0L) {
                tempFile.delete()
                return@withContext false
            }
            tempFile.renameTo(file)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Runs Tesseract OCR over [doc]'s pages (first 20) and returns the combined Arabic text,
     * or null if the trained-data download failed, the file couldn't be opened, or it has no
     * pages. Downloads the Arabic language data on first call — needs network access then.
     */
    suspend fun ocrExtractArabicText(context: Context, doc: PdfDocumentEntity): String? {
        if (!ensureArabicTrainedData(context)) return null
        return withContext(Dispatchers.IO) {
            val pfd = PdfEngine.openFileDescriptor(context, doc.uriString, doc.isLocalFile) ?: return@withContext null
            val tess = TessBaseAPI()
            try {
                if (!tess.init(context.filesDir.absolutePath, OCR_LANGUAGES.joinToString("+"))) return@withContext null
                PdfRenderer(pfd).use { renderer ->
                    val pageCount = minOf(renderer.pageCount, MAX_OCR_PAGES)
                    if (pageCount == 0) return@withContext null
                    val pageTexts = mutableListOf<String>()
                    for (pageIndex in 0 until pageCount) {
                        val text = renderer.openPage(pageIndex).use { page ->
                            val width = page.width * OCR_RENDER_SCALE
                            val height = page.height * OCR_RENDER_SCALE
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            tess.setImage(bitmap)
                            val recognized = tess.utF8Text.orEmpty()
                            bitmap.recycle()
                            recognized
                        }
                        if (text.isNotBlank()) pageTexts.add(text)
                    }
                    pageTexts.joinToString("\n\n")
                }
            } catch (_: Exception) {
                null
            } finally {
                tess.recycle()
                runCatching { pfd.close() }
            }
        }
    }
}

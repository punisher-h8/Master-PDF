package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.example.data.PdfDocumentEntity
import com.example.pdf.PdfEngine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

// OCR'ing a very large scanned book would take a long time with no progress UI, so this
// is capped to the first N pages — plenty for the typical scanned receipt/letter/form.
private const val MAX_OCR_PAGES = 20
private const val OCR_RENDER_SCALE = 2 // render at ~2x display resolution for sharper OCR input

/**
 * Runs on-device ML Kit text recognition over [doc]'s pages and returns the combined text,
 * or null if the file couldn't be opened or it has no pages.
 *
 * Note: ML Kit's on-device text recognizer only supports Latin-script text, so this will not
 * recognize Arabic text in scanned pages — only Latin-script scans benefit from this feature.
 */
suspend fun ocrExtractText(context: Context, doc: PdfDocumentEntity): String? = withContext(Dispatchers.IO) {
    val pfd = PdfEngine.openFileDescriptor(context, doc.uriString, doc.isLocalFile) ?: return@withContext null
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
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
                    val recognized = recognizeText(recognizer, bitmap)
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
        recognizer.close()
        runCatching { pfd.close() }
    }
}

private suspend fun recognizeText(recognizer: TextRecognizer, bitmap: Bitmap): String =
    suspendCancellableCoroutine { continuation ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result -> continuation.resume(result.text) }
            .addOnFailureListener { continuation.resume("") }
    }

package com.example.pdf

import android.content.Context
import android.net.Uri
import com.example.data.PdfDocumentEntity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

// Bounds the line-diff DP table (allocated as (n+1)*(m+1) ints) to a safe memory footprint on a
// mobile device: 1200*1200 ints is ~5.8MB worst case. Documents whose extracted text runs longer
// are only compared up to this many lines.
private const val MAX_COMPARE_LINES = 1200

enum class PdfDiffLineType { UNCHANGED, ADDED, REMOVED }

data class PdfDiffLine(val type: PdfDiffLineType, val text: String)

object PdfCompareEngine {

    private fun openDocument(context: Context, sourceDoc: PdfDocumentEntity): PDDocument? {
        return try {
            if (sourceDoc.isLocalFile) {
                val file = File(sourceDoc.uriString)
                if (!file.exists()) return null
                PDDocument.load(file)
            } else {
                val uri = Uri.parse(sourceDoc.uriString)
                context.contentResolver.openInputStream(uri)?.use { input -> PDDocument.load(input) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractLines(context: Context, sourceDoc: PdfDocumentEntity): List<String>? {
        val document = openDocument(context, sourceDoc) ?: return null
        return try {
            PDFTextStripper().getText(document)
                .lines()
                .map { it.trimEnd() }
                .take(MAX_COMPARE_LINES)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { document.close() }
        }
    }

    /**
     * Compares [docA] and [docB]'s extracted text line by line (standard LCS diff) and returns
     * the result as an ordered sequence of unchanged/added/removed lines, ready to render.
     */
    fun compareDocuments(context: Context, docA: PdfDocumentEntity, docB: PdfDocumentEntity): Result<List<PdfDiffLine>> {
        val linesA = extractLines(context, docA)
            ?: return Result.failure(IllegalStateException("Could not read text from \"${docA.title}\"."))
        val linesB = extractLines(context, docB)
            ?: return Result.failure(IllegalStateException("Could not read text from \"${docB.title}\"."))
        return Result.success(diffLines(linesA, linesB))
    }

    private fun diffLines(a: List<String>, b: List<String>): List<PdfDiffLine> {
        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val result = mutableListOf<PdfDiffLine>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> {
                    result += PdfDiffLine(PdfDiffLineType.UNCHANGED, a[i])
                    i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    result += PdfDiffLine(PdfDiffLineType.REMOVED, a[i])
                    i++
                }
                else -> {
                    result += PdfDiffLine(PdfDiffLineType.ADDED, b[j])
                    j++
                }
            }
        }
        while (i < n) { result += PdfDiffLine(PdfDiffLineType.REMOVED, a[i]); i++ }
        while (j < m) { result += PdfDiffLine(PdfDiffLineType.ADDED, b[j]); j++ }
        return result
    }
}

package com.example.pdf

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.example.data.PaperStyle
import com.example.data.PageSizePreset
import com.example.data.PdfDocumentEntity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// A very long PDF has no progress UI here, so text extraction is capped to a sane page count.
private const val MAX_EXPORT_PAGES = 300

/**
 * Extracts a PDF's plain text (via PdfBox's PDFTextStripper, already a dependency for form
 * filling) and writes it into a minimal, hand-rolled .docx — a zip containing just the three
 * OOXML parts a plain-paragraphs Word document needs. No table/layout/image reconstruction:
 * this is a text-only export, not a faithful visual conversion.
 */
object PdfWordExportEngine {

    private fun ensureDir(context: Context, name: String): File =
        File(context.filesDir, name).apply { if (!exists()) mkdirs() }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_")
            .trim()
        return if (cleaned.isEmpty()) "Document_${System.currentTimeMillis()}" else cleaned
    }

    private fun uniqueFile(context: Context, folder: String, title: String, extension: String): File {
        val dir = ensureDir(context, folder)
        val base = sanitizeFileName(title)
        var candidate = File(dir, "$base.$extension")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$idx.$extension")
            idx++
        }
        return candidate
    }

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

    fun exportToDocx(context: Context, sourceDoc: PdfDocumentEntity, title: String): Result<File> {
        return try {
            val pdDocument = openDocument(context, sourceDoc)
                ?: return Result.failure(IllegalStateException("Could not open this PDF file."))
            val extractedText = pdDocument.use { doc ->
                val stripper = PDFTextStripper()
                stripper.startPage = 1
                stripper.endPage = minOf(doc.numberOfPages, MAX_EXPORT_PAGES)
                stripper.getText(doc)
            }
            if (extractedText.isBlank()) {
                return Result.failure(IllegalStateException("No extractable text found in this PDF (it may be a scanned image — try OCR first)."))
            }
            val outFile = uniqueFile(context, "exports", title, "docx")
            writeDocx(outFile, extractedText)
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Reads a .docx (OOXML) file's plain paragraph text from word/document.xml — every <w:t> run
     * inside a <w:p> paragraph, paragraphs joined by blank lines — and renders it into a new PDF
     * via [PdfEngine.createTextPdf]. Like [exportToDocx], this is a text-only conversion: no
     * tables, images, fonts or layout are reconstructed, only the readable text content.
     */
    // Same cloud/virtual-Uri hang risk as PdfEngine.importExternalPdfToLocal: reading sourceUri
    // can be an unbounded network call, so it's bounded here too instead of blocking forever.
    private const val IMPORT_READ_TIMEOUT_MS = 30_000L

    suspend fun importDocxToPdf(context: Context, sourceUri: Uri, title: String): Result<File> {
        return try {
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: return Result.failure(IllegalStateException("Could not open this Word document."))
            val documentXml = coroutineScope {
                val readJob = async(Dispatchers.IO) {
                    try {
                        input.use { ins -> readDocumentXmlFromDocx(ins) }
                    } catch (_: Exception) {
                        null
                    }
                }
                try {
                    withTimeout(IMPORT_READ_TIMEOUT_MS) { readJob.await() }
                } catch (_: TimeoutCancellationException) {
                    // Closing from here unblocks readJob's still-running read() instead of
                    // leaving it (and the caller) hanging indefinitely.
                    runCatching { input.close() }
                    readJob.cancel()
                    null
                }
            } ?: return Result.failure(IllegalStateException("Could not open this Word document."))
            val bodyText = extractParagraphText(documentXml)
            if (bodyText.isBlank()) {
                return Result.failure(IllegalStateException("No readable text found in this Word document."))
            }
            val cleanTitle = title.trim().ifBlank { "Imported Document" }
            val outFile = PdfEngine.createTextPdf(
                context = context,
                title = cleanTitle,
                subtitle = "Imported from Word",
                bodyText = bodyText,
                paperStyle = PaperStyle.CLEAN_MODERN,
                pageSize = PageSizePreset.A4
            )
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun readDocumentXmlFromDocx(input: java.io.InputStream): String? {
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    return zip.readBytes().toString(Charsets.UTF_8)
                }
                entry = zip.nextEntry
            }
        }
        return null
    }

    private fun extractParagraphText(documentXml: String): String {
        val parser = Xml.newPullParser()
        parser.setInput(documentXml.reader())
        val paragraphs = mutableListOf<String>()
        val currentParagraph = StringBuilder()
        var inTextRun = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    // docx XML uses the "w:" namespace prefix (w:p, w:t); the parser is not
                    // namespace-aware here, so parser.name includes the prefix.
                    when (parser.name.substringAfter(':')) {
                        "p" -> currentParagraph.setLength(0)
                        "t" -> inTextRun = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inTextRun) currentParagraph.append(parser.text)
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "t" -> inTextRun = false
                        "p" -> paragraphs.add(currentParagraph.toString())
                    }
                }
            }
            event = parser.next()
        }
        return paragraphs.joinToString("\n")
    }

    private fun writeDocx(outFile: File, bodyText: String) {
        val paragraphs = bodyText.split("\n").joinToString("") { line ->
            "<w:p><w:r><w:t xml:space=\"preserve\">${escapeXml(line)}</w:t></w:r></w:p>"
        }
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                $paragraphs
                <w:sectPr/>
              </w:body>
            </w:document>
        """.trimIndent()

        val contentTypesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val relsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        FileOutputStream(outFile).use { fos ->
            ZipOutputStream(fos).use { zip ->
                zip.putNextEntry(ZipEntry("[Content_Types].xml"))
                zip.write(contentTypesXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("_rels/.rels"))
                zip.write(relsXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(documentXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

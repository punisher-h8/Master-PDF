package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import com.example.data.CompressionLevel
import com.example.data.PdfDocumentEntity
import com.example.data.SignatureStampRequest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max

/**
 * Dedicated engine for E-Signature & Text/Date Stamping, real JPEG-stream PDF compression,
 * and ISO 32000-2 AES-256 (/V 5 /R 6, "AESV3") password-encrypted PDF 2.0 generation +
 * salted password hashing for local in-app unlock checks.
 */
object PdfSecurityAndToolsEngine {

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

    private fun uniqueFile(context: Context, folder: String, title: String): File {
        val dir = ensureDir(context, folder)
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
     * Bakes a handwritten signature and optional text / date stamp onto a single page or all pages.
     */
    fun applySignatureAndStampsPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        request: SignatureStampRequest
    ): File? {
        val pfd = PdfEngine.openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val outDoc = PdfDocument()
        try {
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return null
                val dateText = if (request.includeDate) {
                    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                } else ""

                for (pageIdx in 0 until renderer.pageCount) {
                    renderer.openPage(pageIdx).use { srcPage ->
                        val pageW = srcPage.width.coerceAtLeast(300)
                        val pageH = srcPage.height.coerceAtLeast(300)
                        val renderW = (pageW * 2).coerceIn(720, 1650)
                        val scale = renderW.toFloat() / max(1, pageW)
                        val renderH = (pageH * scale).toInt().coerceAtLeast(1)

                        val bmp = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageIdx + 1).create()
                        val newPage = outDoc.startPage(pageInfo)
                        val canvas = newPage.canvas
                        canvas.drawBitmap(bmp, null, Rect(0, 0, pageW, pageH), Paint(Paint.FILTER_BITMAP_FLAG))
                        bmp.recycle()

                        val shouldStamp = request.applyToAllPages || pageIdx == request.targetPageIndex
                        if (shouldStamp) {
                            drawSignatureStampOnCanvas(canvas, pageW.toFloat(), pageH.toFloat(), request, dateText)
                        }
                        outDoc.finishPage(newPage)
                    }
                }
            }

            val outFile = uniqueFile(context, "pdfs", title)
            FileOutputStream(outFile).use { outDoc.writeTo(it) }
            return outFile
        } catch (_: Exception) {
            return null
        } finally {
            outDoc.close()
            runCatching { pfd.close() }
        }
    }

    private fun drawSignatureStampOnCanvas(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        request: SignatureStampRequest,
        dateText: String
    ) {
        val boxW = (pageW * request.widthFraction.coerceIn(0.14f, 0.72f))
        val boxH = boxW * 0.42f
        val left = (pageW * request.centerXFraction - boxW / 2f).coerceIn(12f, (pageW - boxW - 12f).coerceAtLeast(12f))
        val top = (pageH * request.centerYFraction - boxH / 2f).coerceIn(12f, (pageH - boxH - 28f).coerceAtLeast(12f))

        if (request.signatureStrokes.isNotEmpty()) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = request.inkColorArgb
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = (boxW * 0.022f).coerceIn(1.8f, 6f)
            }
            request.signatureStrokes.forEach { stroke ->
                val pts = stroke.points
                if (pts.size == 1) {
                    val px = left + pts[0].x * boxW
                    val py = top + pts[0].y * boxH
                    canvas.drawPoint(px, py, strokePaint)
                } else if (pts.size > 1) {
                    val path = Path()
                    path.moveTo(left + pts[0].x * boxW, top + pts[0].y * boxH)
                    for (i in 1 until pts.size) {
                        path.lineTo(left + pts[i].x * boxW, top + pts[i].y * boxH)
                    }
                    canvas.drawPath(path, strokePaint)
                }
            }
        }

        val labelLine = buildString {
            val trimmed = request.textStamp.trim()
            if (trimmed.isNotEmpty()) append(trimmed)
            if (dateText.isNotEmpty()) {
                if (isNotEmpty()) append("  •  ")
                append(dateText)
            }
        }
        if (labelLine.isNotEmpty()) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = request.inkColorArgb
                textSize = (boxW * 0.095f).coerceIn(8.5f, 16f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val textY = if (request.signatureStrokes.isNotEmpty()) {
                top + boxH + textPaint.textSize + 4f
            } else {
                top + boxH * 0.55f
            }
            canvas.drawText(labelLine, left + boxW / 2f, textY.coerceAtMost(pageH - 10f), textPaint)
        }
    }

    private data class EncodedPdfPage(
        val pageWidthPt: Int,
        val pageHeightPt: Int,
        val imageWidthPx: Int,
        val imageHeightPx: Int,
        val jpegBytes: ByteArray
    )

    private fun renderPagesToJpeg(
        context: Context,
        sourceDoc: PdfDocumentEntity,
        targetWidthPx: Int,
        jpegQuality: Int
    ): List<EncodedPdfPage>? {
        val pfd = PdfEngine.openFileDescriptor(context, sourceDoc.uriString, sourceDoc.isLocalFile) ?: return null
        val pages = mutableListOf<EncodedPdfPage>()
        try {
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return null
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        val pageW = page.width.coerceAtLeast(200)
                        val pageH = page.height.coerceAtLeast(200)
                        val safeW = targetWidthPx.coerceIn(480, 1800)
                        val scale = safeW.toFloat() / max(1, pageW)
                        val safeH = (pageH * scale).toInt().coerceAtLeast(1)

                        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val baos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(25, 95), baos)
                        bmp.recycle()

                        pages.add(
                            EncodedPdfPage(
                                pageWidthPt = pageW,
                                pageHeightPt = pageH,
                                imageWidthPx = safeW,
                                imageHeightPx = safeH,
                                jpegBytes = baos.toByteArray()
                            )
                        )
                    }
                }
            }
            return pages
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { pfd.close() }
        }
    }

    /**
     * Compresses any PDF by re-encoding pages into genuine `/Filter /DCTDecode` JPEG streams
     * inside a compact PDF container.
     */
    fun compressPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        level: CompressionLevel
    ): File? {
        val pages = renderPagesToJpeg(context, sourceDoc, level.renderWidthPx, level.jpegQuality) ?: return null
        val outFile = uniqueFile(context, "pdfs", title)
        return try {
            writePdfContainer(outFile, pages, password = null)
            outFile
        } catch (_: Exception) {
            outFile.delete()
            null
        }
    }

    /**
     * Generates a genuine ISO 32000-2 AES-256 (/V 5 /R 6) password-encrypted PDF 2.0 copy for
     * secure export/sharing so external viewers require [password] to open the document.
     */
    fun createPasswordProtectedExportPdf(
        context: Context,
        sourceDoc: PdfDocumentEntity,
        password: String
    ): File? {
        val pages = renderPagesToJpeg(context, sourceDoc, targetWidthPx = 1150, jpegQuality = 82) ?: return null
        val outFile = uniqueFile(context, "protected_pdfs", "${sourceDoc.title}_protected")
        return try {
            writePdfContainer(outFile, pages, password = password)
            outFile
        } catch (_: Exception) {
            outFile.delete()
            null
        }
    }

    /**
     * Creates a salted SHA-256 hash (`saltHex:digestHex`) for local in-app unlock verification.
     */
    fun hashPassword(password: String): String {
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val digest = sha256(salt + password.toByteArray(StandardCharsets.UTF_8))
        return "${toHex(salt)}:${toHex(digest)}"
    }

    /**
     * Verifies a candidate password against a stored `saltHex:digestHex` hash.
     */
    fun verifyPassword(password: String, storedHash: String?): Boolean {
        if (storedHash.isNullOrBlank()) return true
        val parts = storedHash.split(":")
        if (parts.size != 2) return false
        val salt = fromHex(parts[0]) ?: return false
        val expected = fromHex(parts[1]) ?: return false
        val actual = sha256(salt + password.toByteArray(StandardCharsets.UTF_8))
        return MessageDigest.isEqual(expected, actual)
    }

    private fun writePdfContainer(
        outFile: File,
        pages: List<EncodedPdfPage>,
        password: String?
    ) {
        val out = ByteArrayOutputStream()
        fun writeAscii(s: String) {
            out.write(s.toByteArray(StandardCharsets.ISO_8859_1))
        }

        val fileId = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val encryption = password?.let { prepareAes256Encryption(it) }

        // AES-256 (/V 5 /R 6) requires a PDF 2.0 header; plain output stays PDF 1.4 for maximum
        // compatibility with older readers that don't need encryption at all.
        writeAscii(if (encryption != null) "%PDF-2.0\n" else "%PDF-1.4\n")
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        // Object layout:
        // 1: Catalog
        // 2: Pages
        // For each page i (0..N-1):
        //   pageObj   = 3 + i*3
        //   imgObj    = 4 + i*3
        //   streamObj = 5 + i*3
        // Optional Encrypt dict (if password != null): 3 + N*3
        val pageCount = pages.size
        val encryptObjNum = if (encryption != null) 3 + pageCount * 3 else -1
        val totalObjects = if (encryption != null) encryptObjNum else 2 + pageCount * 3
        val offsets = LongArray(totalObjects + 1)

        // 1: Catalog
        offsets[1] = out.size().toLong()
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // 2: Pages
        val kids = (0 until pageCount).joinToString(" ") { "${3 + it * 3} 0 R" }
        offsets[2] = out.size().toLong()
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [ $kids ] /Count $pageCount >>\nendobj\n")

        pages.forEachIndexed { idx, p ->
            val pageObj = 3 + idx * 3
            val imgObj = 4 + idx * 3
            val contentObj = 5 + idx * 3

            // Page object
            offsets[pageObj] = out.size().toLong()
            writeAscii(
                "$pageObj 0 obj\n" +
                    "<< /Type /Page /Parent 2 0 R " +
                    "/MediaBox [0 0 ${p.pageWidthPt} ${p.pageHeightPt}] " +
                    "/Resources << /XObject << /Im0 $imgObj 0 R >> /ProcSet [/PDF /ImageC] >> " +
                    "/Contents $contentObj 0 R >>\nendobj\n"
            )

            // Image XObject (JPEG stream). AESV3 (AES-256) encrypts every string/stream with the
            // file encryption key directly (random IV per object) — unlike RC4/AESV2, there is
            // no per-object key derivation from the object/generation number.
            val imgStreamBytes = if (encryption != null) {
                encryptStreamAes256(encryption.fileKey, p.jpegBytes)
            } else {
                p.jpegBytes
            }
            offsets[imgObj] = out.size().toLong()
            writeAscii(
                "$imgObj 0 obj\n" +
                    "<< /Type /XObject /Subtype /Image " +
                    "/Width ${p.imageWidthPx} /Height ${p.imageHeightPx} " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 " +
                    "/Filter /DCTDecode /Length ${imgStreamBytes.size} >>\nstream\n"
            )
            out.write(imgStreamBytes)
            writeAscii("\nendstream\nendobj\n")

            // Content stream drawing /Im0 across MediaBox
            val rawContent = "q\n${p.pageWidthPt} 0 0 ${p.pageHeightPt} 0 0 cm\n/Im0 Do\nQ\n"
                .toByteArray(StandardCharsets.ISO_8859_1)
            val contentBytes = if (encryption != null) {
                encryptStreamAes256(encryption.fileKey, rawContent)
            } else {
                rawContent
            }
            offsets[contentObj] = out.size().toLong()
            writeAscii("$contentObj 0 obj\n<< /Length ${contentBytes.size} >>\nstream\n")
            out.write(contentBytes)
            writeAscii("\nendstream\nendobj\n")
        }

        if (encryption != null) {
            offsets[encryptObjNum] = out.size().toLong()
            writeAscii(
                "$encryptObjNum 0 obj\n" +
                    "<< /Filter /Standard /V 5 /R 6 /Length 256 " +
                    "/CF << /StdCF << /AuthEvent /DocOpen /CFM /AESV3 /Length 32 >> >> " +
                    "/StmF /StdCF /StrF /StdCF " +
                    "/P ${encryption.permissions} " +
                    "/EncryptMetadata true " +
                    "/O <${toHex(encryption.oEntry)}> " +
                    "/U <${toHex(encryption.uEntry)}> " +
                    "/OE <${toHex(encryption.oeEntry)}> " +
                    "/UE <${toHex(encryption.ueEntry)}> " +
                    "/Perms <${toHex(encryption.permsEntry)}> >>\nendobj\n"
            )
        }

        val xrefOffset = out.size().toLong()
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (objNum in 1..totalObjects) {
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offsets[objNum]))
        }

        val idHex = toHex(fileId)
        val encryptRef = if (encryption != null) " /Encrypt $encryptObjNum 0 R" else ""
        writeAscii(
            "trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R$encryptRef /ID [<$idHex> <$idHex>] >>\n" +
                "startxref\n$xrefOffset\n%%EOF\n"
        )

        FileOutputStream(outFile).use { fos ->
            fos.write(out.toByteArray())
        }
    }

    // ---------------------------------------------------------------------------------------
    // ISO 32000-2 Standard Security Handler, revision 6 (AES-256 / "AESV3")
    // ---------------------------------------------------------------------------------------

    private data class Aes256EncryptionMaterial(
        val fileKey: ByteArray,
        val oEntry: ByteArray,
        val uEntry: ByteArray,
        val oeEntry: ByteArray,
        val ueEntry: ByteArray,
        val permsEntry: ByteArray,
        val permissions: Int
    )

    /** Passwords are limited to 127 UTF-8 bytes per spec; non-ASCII input is not SASLprep-normalized. */
    private fun preparePasswordBytes(password: String): ByteArray {
        val raw = password.toByteArray(StandardCharsets.UTF_8)
        return if (raw.size > 127) raw.copyOf(127) else raw
    }

    private fun prepareAes256Encryption(password: String): Aes256EncryptionMaterial {
        val permissions = -4 // 0xFFFFFFFC (allow standard viewing/printing once unlocked)
        val passwordBytes = preparePasswordBytes(password)
        val fileKey = ByteArray(32).apply { SecureRandom().nextBytes(this) }

        // Algorithm 8: user password validation/key salts + U/UE
        val userValidationSalt = randomBytes(8)
        val userKeySalt = randomBytes(8)
        val uHash = computeHash2B(passwordBytes, userValidationSalt, ByteArray(0))
        val uEntry = uHash + userValidationSalt + userKeySalt // 48 bytes
        val userIntermediateKey = computeHash2B(passwordBytes, userKeySalt, ByteArray(0))
        val ueEntry = aesCbcNoPadding(userIntermediateKey, ByteArray(16), fileKey, encrypt = true)

        // Algorithm 9: owner password validation/key salts + O/OE (uses the same password; the
        // owner entry is bound to the full 48-byte U string per spec)
        val ownerValidationSalt = randomBytes(8)
        val ownerKeySalt = randomBytes(8)
        val oHash = computeHash2B(passwordBytes, ownerValidationSalt, uEntry)
        val oEntry = oHash + ownerValidationSalt + ownerKeySalt // 48 bytes
        val ownerIntermediateKey = computeHash2B(passwordBytes, ownerKeySalt, uEntry)
        val oeEntry = aesCbcNoPadding(ownerIntermediateKey, ByteArray(16), fileKey, encrypt = true)

        // Algorithm 10: encrypted Perms entry
        val permsEntry = computePerms(fileKey, permissions, encryptMetadata = true)

        return Aes256EncryptionMaterial(
            fileKey = fileKey,
            oEntry = oEntry,
            uEntry = uEntry,
            oeEntry = oeEntry,
            ueEntry = ueEntry,
            permsEntry = permsEntry,
            permissions = permissions
        )
    }

    /**
     * Algorithm 2.B: the iterative SHA-256/384/512 + AES-128-CBC hash used to derive both the
     * U/O validation hashes and the intermediate keys that wrap the file encryption key.
     */
    private fun computeHash2B(password: ByteArray, salt: ByteArray, extra: ByteArray): ByteArray {
        var k = sha256(password + salt + extra)
        var round = 0
        while (true) {
            val block = password + k + extra
            val k1 = ByteArray(block.size * 64)
            for (i in 0 until 64) {
                System.arraycopy(block, 0, k1, i * block.size, block.size)
            }
            val e = aesCbcNoPadding(k.copyOf(16), k.copyOfRange(16, 32), k1, encrypt = true)
            var modSum = 0
            for (i in 0 until 16) modSum += (e[i].toInt() and 0xFF)
            k = when (modSum % 3) {
                0 -> sha256(e)
                1 -> sha384(e)
                else -> sha512(e)
            }
            round++
            if (round >= 64 && (e[e.size - 1].toInt() and 0xFF) <= round - 32) break
        }
        return k.copyOf(32)
    }

    /**
     * Algorithm 10: builds and AES-256-ECB-encrypts the 16-byte Perms entry.
     *
     * ECB is normally unsafe because it repeats the same ciphertext for repeated plaintext
     * blocks, but ISO 32000-2 Algorithm 10 explicitly mandates AES-256-ECB-no-padding here, on
     * exactly one 16-byte block — there is no "repeated block" pattern to leak. A PDF reader
     * that doesn't get this exact bytes-in/bytes-out would reject the file, so this is spec
     * compliance, not a choice between algorithms.
     */
    @Suppress("GetInstance")
    private fun computePerms(fileKey: ByteArray, permissions: Int, encryptMetadata: Boolean): ByteArray {
        val buf = ByteArray(16)
        buf[0] = (permissions and 0xFF).toByte()
        buf[1] = ((permissions ushr 8) and 0xFF).toByte()
        buf[2] = ((permissions ushr 16) and 0xFF).toByte()
        buf[3] = ((permissions ushr 24) and 0xFF).toByte()
        buf[4] = 0xFF.toByte()
        buf[5] = 0xFF.toByte()
        buf[6] = 0xFF.toByte()
        buf[7] = 0xFF.toByte()
        buf[8] = if (encryptMetadata) 'T'.code.toByte() else 'F'.code.toByte()
        buf[9] = 'a'.code.toByte()
        buf[10] = 'd'.code.toByte()
        buf[11] = 'b'.code.toByte()
        val random = randomBytes(4)
        System.arraycopy(random, 0, buf, 12, 4)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"))
        return cipher.doFinal(buf)
    }

    /**
     * Algorithm 1.A: encrypts a string/stream with AESV3 — a fresh random 16-byte IV followed by
     * AES-256-CBC-PKCS7 ciphertext, using the file encryption key directly (no per-object key).
     */
    private fun encryptStreamAes256(fileKey: ByteArray, data: ByteArray): ByteArray {
        val iv = randomBytes(16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"), IvParameterSpec(iv))
        return iv + cipher.doFinal(data)
    }

    private fun aesCbcNoPadding(key: ByteArray, iv: ByteArray, data: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).apply { SecureRandom().nextBytes(this) }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun sha384(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-384").digest(bytes)

    private fun sha512(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(bytes)

    private fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { String.format(Locale.US, "%02x", it) }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return try {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (_: Exception) {
            null
        }
    }
}

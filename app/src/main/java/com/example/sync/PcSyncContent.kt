package com.example.sync

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.example.data.AnnotationStamp
import com.example.data.InkStroke
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.pdf.PdfEngine
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Draws a document's strokes into a copy of it. Returns null if the document cannot be read. */
internal typealias AnnotationRenderer = (PdfDocumentEntity, Map<Int, List<InkStroke>>, File) -> File?

/** Changes when the file, the title, the annotations or the lock of a document change. */
internal fun pdfFingerprint(file: File, title: String, annotations: List<AnnotationStamp>, locked: Boolean): String {
    val hash = if (annotations.isEmpty()) "0" else {
        sha256Hex(annotations.sortedBy { it.pageIndex }.joinToString(",") { "${it.pageIndex}:${it.updatedAt}" })
    }
    return "${file.length()}:${file.lastModified()}:$hash:$locked:$title"
}

internal fun sha256Hex(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).toHex()

internal fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

/** The documents and images on this phone, and the file to send for each of them. */
internal class PcSyncContent(
    private val context: Context,
    private val repository: PdfRepository,
    private val dao: PdfDao,
    private val renderAnnotated: AnnotationRenderer = { doc, strokes, target ->
        PdfEngine.exportAnnotatedPdf(context, doc, strokes, target)
    }
) {
    /** Holds what is only needed during a pass. */
    val cacheDir = File(context.cacheDir, "pc-sync")

    fun clearCache() {
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
    }

    /**
     * Documents come from the library, images from [registry]: only recorded images are ours to send.
     * A document that came from the PC is not sent back, so once it has annotations there is a PDF_COPY
     * item beside it, which takes them to the PC in a file of its own.
     */
    suspend fun items(registry: List<SyncItemEntity>): List<LocalItem> {
        val annotations = dao.getAnnotationStamps().groupBy { it.documentId }
        val fromPc = registry.filter { it.kind == "PDF" && it.state == "FROM_PC" }.map { it.localKey }.toSet()
        val documents = dao.getLocalDocuments().flatMap { doc ->
            val file = sharedFile(doc)?.takeIf { it.isFile } ?: return@flatMap emptyList()
            val key = doc.id.toString()
            val stamps = annotations[doc.id].orEmpty()
            val item = LocalItem("PDF", key, doc.title, pdfFingerprint(file, doc.title, stamps, doc.isLocked))
            if (key !in fromPc || stamps.isEmpty()) return@flatMap listOf(item)
            listOf(item, item.copy(kind = "PDF_COPY", title = doc.title + PHONE_COPY_MARK))
        }
        val images = registry.filter { it.kind == "IMAGE" }.mapNotNull { row ->
            val image = try {
                findImage(row.localKey)
            } catch (e: Exception) {
                null // It cannot be looked up right now.
            }
            image?.let { LocalItem("IMAGE", row.localKey, it.name, it.fingerprint) }
        }
        return documents + images
    }

    /** The document whose file is just this. Only files of the same size are read. */
    suspend fun documentWith(size: Long, sha256: String): PdfDocumentEntity? = dao.getLocalDocuments().firstOrNull {
        val file = File(it.uriString)
        try {
            file.length() == size && sha256Hex(file).equals(sha256, ignoreCase = true)
        } catch (e: IOException) {
            false // Gone meanwhile.
        }
    }

    /** The fingerprint of a document, as [items] gives it. */
    suspend fun fingerprintOf(doc: PdfDocumentEntity): String {
        val annotations = dao.getAnnotationsForDocument(doc.id)
            .map { AnnotationStamp(it.documentId, it.pageIndex, it.updatedAt) }
        return pdfFingerprint(File(doc.uriString), doc.title, annotations, doc.isLocked)
    }

    /** Whether an item that [items] left out was deleted, not just out of reach for the moment. */
    fun isGone(row: SyncItemEntity): Boolean = try {
        row.kind != "IMAGE" || findImage(row.localKey) == null
    } catch (e: Exception) {
        false
    }

    /**
     * The file to send for [item], or null if the item has gone since it was collected. Throws if it
     * cannot be read. Pass the file to [release] afterwards.
     */
    suspend fun fileFor(item: LocalItem): File? {
        if (item.kind == "IMAGE") return imageFile(item.localKey)
        // Read again: the document may have been locked since the items were collected.
        val doc = dao.getDocumentById(item.localKey.toLong()) ?: return null
        val file = sharedFile(doc)?.takeIf { it.isFile } ?: return null
        if (doc.isLocked && item.kind == "PDF") return file
        val strokes = repository.getAllStrokesMap(doc.id)
        val annotated = strokes.values.any { it.isNotEmpty() }
        if (item.kind == "PDF_COPY" && !annotated) return null // Just removed: the PC has the document itself.
        if (doc.isLocked || !annotated) return file
        return renderAnnotated(doc, strokes, tempFile()) ?: throw IOException("The document cannot be rendered")
    }

    /** Whether a copy may have failed for lack of space, which says nothing about the item. */
    fun isStorageLow() = cacheDir.usableSpace < LOW_STORAGE_BYTES

    fun release(file: File) {
        if (file.parentFile == cacheDir) file.delete()
    }

    fun tempFile(): File {
        cacheDir.mkdirs()
        return File.createTempFile("item-", ".tmp", cacheDir)
    }

    /**
     * The images in the gallery that this app saved, as content URIs. It holds no storage permission,
     * so the gallery shows it no other ones. Before API 29 they cannot be told apart.
     */
    fun galleryImages(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) queryGalleryImages() else emptyList()

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryGalleryImages(): List<String> {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val folder = "${Environment.DIRECTORY_PICTURES}/Master PDF"
        return context.contentResolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} IN (?, ?)",
            arrayOf(folder, "$folder/"), // MediaStore adds the slash.
            null
        )?.use { cursor ->
            List(cursor.count) {
                cursor.moveToPosition(it)
                ContentUris.withAppendedId(collection, cursor.getLong(0)).toString()
            }
        }.orEmpty()
    }

    // What may leave the phone: never the open file of a locked document.
    private fun sharedFile(doc: PdfDocumentEntity): File? =
        if (doc.isLocked) doc.protectedExportPath?.takeIf { it.isNotBlank() }?.let(::File) else File(doc.uriString)

    private class Image(val name: String, val fingerprint: String)

    // Null if the image is gone. Throws if that cannot be told.
    private fun findImage(key: String): Image? {
        if (!isContentUri(key)) {
            val file = File(key)
            return if (file.isFile) Image(file.name, "${file.length()}:${file.lastModified()}") else null
        }
        val uri = Uri.parse(key)
        val columns = arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE)
        val cursor = context.contentResolver.query(uri, columns, null, null, null)
            ?: throw IOException("The gallery did not answer")
        return cursor.use {
            if (!it.moveToFirst()) return null
            val size = it.getLong(1).takeIf { size -> size > 0 }
                ?: context.contentResolver.openFileDescriptor(uri, "r")?.use { file -> file.statSize }
            Image(it.getString(0) ?: "image.jpg", size.toString())
        }
    }

    private fun imageFile(key: String): File? {
        if (!isContentUri(key)) return File(key).takeIf { it.isFile }
        val input = context.contentResolver.openInputStream(Uri.parse(key)) ?: return null
        val copy = tempFile()
        input.use { from -> copy.outputStream().use { from.copyTo(it) } }
        return copy
    }

    private fun isContentUri(key: String) = key.startsWith("content:")

    private companion object {
        // Always Arabic, as the mark that the PC puts on its own copies.
        const val PHONE_COPY_MARK = " (نسخة الهاتف)"
        const val LOW_STORAGE_BYTES = 50L * 1024 * 1024
    }
}

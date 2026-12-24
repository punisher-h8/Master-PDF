package com.example.drive

import java.io.File
import java.io.IOException

/** One user's Drive, in memory. */
class FakeDrive : DriveApi {
    class Upload(val existingId: String?, val projectId: String, val text: String)

    val files = LinkedHashMap<String, Pair<DriveFile, ByteArray>>()
    val uploads = mutableListOf<Upload>()
    val deleted = mutableListOf<String>()
    var lists = 0
    private var clock = 0

    /** Thrown by every request while set. */
    var down: Throwable? = null
    var beforeUpload: suspend (String) -> Unit = {}
    var beforeDownload: suspend (DriveFile) -> Unit = {}

    fun put(projectId: String, text: String): DriveFile {
        val bytes = text.toByteArray()
        val file = DriveFile(
            "f${++clock}", "$projectId.pdf", bytes.size.toLong(), hex("MD5", bytes), hex("SHA-256", bytes),
            "2026-01-01T00:00:%02d.000Z".format(clock)
        )
        files[file.id] = file to bytes
        return file
    }

    fun text(projectId: String) = files.values.single { it.first.name == "$projectId.pdf" }.second.decodeToString()

    override suspend fun list(name: String?): List<DriveFile> {
        lists++
        down?.let { throw it }
        return files.values.map { it.first }.filter { name == null || it.name == name }
    }

    override suspend fun upload(existingId: String?, projectId: String, pdf: LocalPdf): DriveFile {
        uploads += Upload(existingId, projectId, pdf.file.readText())
        beforeUpload(projectId)
        down?.let { throw it }
        if (existingId != null && existingId !in files) throw DriveNotFoundException()
        val made = put(projectId, pdf.file.readText())
        if (existingId == null) return made
        val (file, bytes) = files.remove(made.id)!!
        return file.copy(id = existingId).also { files[existingId] = it to bytes }
    }

    override suspend fun download(file: DriveFile, target: File) {
        beforeDownload(file)
        down?.let { throw it }
        target.parentFile!!.mkdirs()
        target.writeBytes((files[file.id] ?: throw DriveNotFoundException()).second)
    }

    override suspend fun delete(fileId: String) {
        down?.let { throw it }
        deleted += fileId
        files.remove(fileId)
    }
}

val offline get() = IOException("offline")

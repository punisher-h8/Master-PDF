package com.example.drive

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The largest file that is backed up. */
internal const val MAX_BACKUP_BYTES = 500L * 1024 * 1024

/** Changes when the file does. */
internal fun fileFingerprint(file: File) = "${file.length()}:${file.lastModified()}"

/** The name of a project's file in Drive. */
internal fun driveFileName(projectId: String) = "$projectId.pdf"

private val PROJECT_ID = Regex("[a-zA-Z0-9_\\-]{1,128}")

/** Whether [id] can stand in a file name and a query as it is. */
internal fun isProjectId(id: String?) = id != null && PROJECT_ID.matches(id)

/** A PDF on the phone with the checksums it had when it was read. */
class LocalPdf internal constructor(
    val file: File, val size: Long, val md5: String, val sha256: String, internal val fingerprint: String
) {
    /** Whether the file is no longer the one that was read. */
    internal fun isReplaced() = fileFingerprint(file) != fingerprint

    companion object {
        /** [checkpoint] is called again and again, and may throw to end the reading. */
        fun read(file: File, checkpoint: () -> Unit = {}): LocalPdf {
            val md5 = MessageDigest.getInstance("MD5")
            val sha256 = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val fingerprint = fileFingerprint(file)
            try {
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkpoint()
                        val read = input.read(buffer)
                        if (read < 0) break
                        md5.update(buffer, 0, read)
                        sha256.update(buffer, 0, read)
                        size += read
                    }
                }
            } catch (e: IOException) {
                throw DriveLocalFileException()
            }
            return LocalPdf(file, size, md5.digest().toHex(), sha256.digest().toHex(), fingerprint)
        }
    }
}

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

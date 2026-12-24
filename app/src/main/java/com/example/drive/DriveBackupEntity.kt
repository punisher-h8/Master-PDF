package com.example.drive

import androidx.room.Entity

enum class BackupState {
    /** Waits to be uploaded. */
    PENDING,

    /** In Drive, as the version with the recorded fingerprint. */
    DONE,

    /** The version with the recorded fingerprint is too large to be backed up. */
    SKIPPED,

    /** The project was deleted, and its Drive file has to go too. */
    DELETE
}

/**
 * The backup of one cloud project of one user. A row also says that the project is this user's: the
 * library on the phone is shared by everyone who signs in on it.
 */
@Entity(tableName = "drive_backups", primaryKeys = ["uid", "projectId"])
data class DriveBackupEntity(
    val uid: String,
    val projectId: String,
    val documentId: Long,
    /** Size and time of the file that was handled last. */
    val fingerprint: String?,
    val driveFileId: String?,
    val state: BackupState,
    val updatedAt: Long = System.currentTimeMillis()
)

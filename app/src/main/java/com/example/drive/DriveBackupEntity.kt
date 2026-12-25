package com.example.drive

import androidx.room.Entity

enum class BackupState {
    /** Waits to be uploaded. */
    PENDING,

    /** In Drive, as the version with the recorded fingerprint. */
    DONE,

    /** Too large to be backed up. */
    SKIPPED,

    /** Drive holds another version than the one this phone last confirmed there. Neither is touched. */
    CONFLICT,

    /** The project was deleted on another phone. The document here is kept, but not backed up again. */
    GONE,

    /** The user deleted the project itself: whatever Drive holds of it has to go too. */
    DELETE,

    /**
     * The user deleted the document. Its project and its Drive file go too, but only if Drive still holds
     * the version that this phone last confirmed there.
     */
    DELETE_DOCUMENT,

    /**
     * The document has no project yet, and is this user's: nobody else on this phone may link it. The row
     * has [unlinkedKey] in place of a project.
     */
    UNLINKED;

    /** The project is about to go. */
    val isDeletion: Boolean get() = this == DELETE || this == DELETE_DOCUMENT
}

/** Never a project id: those have no colon. */
internal fun unlinkedKey(documentId: Long) = "unlinked:$documentId"

/**
 * The backup of one cloud project of one user. A row also says that the project is this user's: the
 * library on the phone is shared by everyone who signs in on it.
 */
@Entity(tableName = "drive_backups", primaryKeys = ["uid", "projectId"])
data class DriveBackupEntity(
    val uid: String,
    val projectId: String,
    val documentId: Long,
    /** Size and time of the local file whose content was last confirmed to be in Drive. */
    val fingerprint: String?,
    val driveFileId: String?,
    /** Drive's own checksum of that content. Null if this phone never confirmed any. */
    val confirmedMd5: String?,
    /** The document's lock that Drive was last told about. */
    val lockHash: String?,
    val state: BackupState,
    val updatedAt: Long = System.currentTimeMillis()
)

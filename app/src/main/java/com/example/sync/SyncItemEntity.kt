package com.example.sync

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** What the phone remembers about one item it has sent to the PC or received from it. */
@Entity(tableName = "sync_items", indices = [Index(value = ["kind", "localKey"], unique = true)])
data class SyncItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `PDF`, `IMAGE`, `PC_PDF`, or `PDF_COPY` for the annotated copy of a document that came from the PC. */
    val kind: String,
    /** The docId for PDF and PDF_COPY, the content URI or absolute path for IMAGE, the PC fileId for PC_PDF. */
    val localKey: String,
    /** The last fingerprint seen and handled. */
    val fingerprint: String?,
    val sentSha256: String?,
    /** `BASELINE`, `PENDING`, `SYNCED`, `FROM_PC`, or `SKIPPED` if it cannot be sent as it is. */
    val state: String,
    /** The document a PC_PDF became. Null if the PC's version could not be read, so nothing was imported. */
    val linkedDocId: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

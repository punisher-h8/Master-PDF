package com.example.drive

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.example.data.PdfDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DriveBackupDao {
    @Query("SELECT * FROM drive_backups WHERE uid = :uid")
    suspend fun all(uid: String): List<DriveBackupEntity>

    /** [all], again after every change. */
    @Query("SELECT * FROM drive_backups WHERE uid = :uid")
    fun observe(uid: String): Flow<List<DriveBackupEntity>>

    @Query("SELECT * FROM drive_backups WHERE uid = :uid AND projectId = :projectId")
    suspend fun find(uid: String, projectId: String): DriveBackupEntity?

    /** The projects known to belong to any user of this phone. */
    @Query("SELECT DISTINCT projectId FROM drive_backups")
    suspend fun knownProjects(): List<String>

    @Query("SELECT COUNT(*) FROM drive_backups WHERE uid = :uid AND state = 'DELETE'")
    suspend fun deletionCount(uid: String): Int

    @Upsert
    suspend fun upsert(row: DriveBackupEntity)

    /**
     * Notes that [projectId] is this user's and that [documentId] is its document. What is known about
     * the file in Drive stays. A project that was to be deleted and is linked again is wanted again.
     */
    @Transaction
    suspend fun claim(uid: String, projectId: String, documentId: Long) {
        val row = find(uid, projectId)
        if (row != null && row.documentId == documentId && row.state != BackupState.DELETE) return
        upsert(
            DriveBackupEntity(uid, projectId, documentId, fingerprint = null, row?.driveFileId, BackupState.PENDING)
        )
    }

    /** Has the Drive file of a deleted project deleted, now or once there is a connection. */
    @Transaction
    suspend fun queueDeletion(uid: String, projectId: String) {
        val row = find(uid, projectId)
        upsert(
            DriveBackupEntity(
                uid, projectId, row?.documentId ?: 0, row?.fingerprint, row?.driveFileId, BackupState.DELETE
            )
        )
    }

    /** Changes nothing about a project that was deleted meanwhile. */
    @Query(
        "UPDATE drive_backups SET state = :state, fingerprint = :fingerprint, documentId = :documentId, updatedAt = :at " +
            "WHERE uid = :uid AND projectId = :projectId AND state != 'DELETE'"
    )
    suspend fun setState(
        uid: String,
        projectId: String,
        documentId: Long,
        state: BackupState,
        fingerprint: String?,
        at: Long = System.currentTimeMillis()
    )

    @Query("UPDATE drive_backups SET driveFileId = :fileId WHERE uid = :uid AND projectId = :projectId")
    suspend fun setDriveFile(uid: String, projectId: String, fileId: String)

    /** The Drive file is remembered even if the project was deleted meanwhile, so that it is deleted too. */
    @Transaction
    suspend fun markDone(uid: String, projectId: String, documentId: Long, fingerprint: String, fileId: String) {
        setDriveFile(uid, projectId, fileId)
        setState(uid, projectId, documentId, BackupState.DONE, fingerprint)
    }

    /** Ends a deletion that was carried out, unless the project was linked again meanwhile. */
    @Query("DELETE FROM drive_backups WHERE uid = :uid AND projectId = :projectId AND state = 'DELETE'")
    suspend fun deletionDone(uid: String, projectId: String)

    @Query("DELETE FROM drive_backups WHERE uid = :uid AND projectId = :projectId")
    suspend fun forget(uid: String, projectId: String)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDocument(document: PdfDocumentEntity): Long

    @Query(
        "UPDATE pdf_documents SET uriString = :path, isLocalFile = 1, fileSizeBytes = :size, pageCount = :pages, " +
            "thumbnailPath = :thumbnail WHERE id = :id"
    )
    suspend fun updateDocumentFile(id: Long, path: String, size: Long, pages: Int, thumbnail: String?)

    /**
     * Adds a document restored from Drive, or gives the one that lost its file the new one, together with
     * the row that says it is backed up: it must not be uploaded again.
     */
    @Transaction
    suspend fun saveRestored(uid: String, projectId: String, document: PdfDocumentEntity, fingerprint: String, fileId: String): Long {
        val id = if (document.id == 0L) insertDocument(document) else document.id.also {
            updateDocumentFile(it, document.uriString, document.fileSizeBytes, document.pageCount, document.thumbnailPath)
        }
        upsert(DriveBackupEntity(uid, projectId, id, fingerprint, fileId, BackupState.DONE))
        return id
    }
}

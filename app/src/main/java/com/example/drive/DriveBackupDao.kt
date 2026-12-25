package com.example.drive

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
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

    /** The projects known to belong to other users of this phone only. */
    @Query(
        "SELECT DISTINCT projectId FROM drive_backups WHERE uid != :uid " +
            "AND projectId NOT IN (SELECT projectId FROM drive_backups WHERE uid = :uid)"
    )
    fun observeForeignProjects(uid: String): Flow<List<String>>

    /**
     * Notes that [projectId] is this user's and that [documentId] is its document. What is known about
     * the file in Drive stays. A project that was deleted and is linked again is wanted again.
     */
    @Transaction
    suspend fun claim(uid: String, projectId: String, documentId: Long) {
        val row = find(uid, projectId)
        val over = row?.state == BackupState.DELETE || row?.state == BackupState.GONE
        if (row != null && row.documentId == documentId && !over) return
        upsert(
            DriveBackupEntity(
                uid, projectId, documentId, fingerprint = null, row?.driveFileId, row?.confirmedMd5, row?.lockHash,
                BackupState.PENDING
            )
        )
    }

    /** Has the Drive file of a deleted project deleted, now or once there is a connection. */
    @Transaction
    suspend fun queueDeletion(uid: String, projectId: String) {
        val row = find(uid, projectId)
        upsert(
            DriveBackupEntity(
                uid, projectId, row?.documentId ?: 0, row?.fingerprint, row?.driveFileId, row?.confirmedMd5,
                row?.lockHash, BackupState.DELETE
            )
        )
    }

    /** Changes nothing about a project that was deleted meanwhile. */
    @Query(
        "UPDATE drive_backups SET state = :state, updatedAt = :at " +
            "WHERE uid = :uid AND projectId = :projectId AND state != 'DELETE'"
    )
    suspend fun setState(uid: String, projectId: String, state: BackupState, at: Long = System.currentTimeMillis())

    @Query(
        "UPDATE drive_backups SET driveFileId = :fileId, confirmedMd5 = :md5, fingerprint = :fingerprint, " +
            "lockHash = :lockHash WHERE uid = :uid AND projectId = :projectId"
    )
    suspend fun setConfirmed(uid: String, projectId: String, fingerprint: String, fileId: String, md5: String?, lockHash: String?)

    /**
     * Notes what Drive now holds: the content that the local file had as [fingerprint]. That is remembered
     * even if the project was deleted meanwhile, so that the Drive file is deleted too.
     */
    @Transaction
    suspend fun confirm(
        uid: String, projectId: String, fingerprint: String, fileId: String, md5: String?, lockHash: String?,
        state: BackupState = BackupState.DONE
    ) {
        setConfirmed(uid, projectId, fingerprint, fileId, md5, lockHash)
        setState(uid, projectId, state)
    }

    @Query("UPDATE drive_backups SET lockHash = :lockHash WHERE uid = :uid AND projectId = :projectId")
    suspend fun setLock(uid: String, projectId: String, lockHash: String?)

    @Query("UPDATE pdf_documents SET cloudProjectId = :projectId WHERE id = :documentId")
    suspend fun setProjectOf(documentId: Long, projectId: String?)

    /** Moves a document out of a project it shares with something else, into one of its own. */
    @Transaction
    suspend fun moveToOwnProject(uid: String, documentId: Long, from: String, to: String) {
        setProjectOf(documentId, to)
        // Never a deletion: what Drive holds of the old project stays.
        if (find(uid, from)?.let { it.documentId == documentId && it.state != BackupState.DELETE } == true) forget(uid, from)
        claim(uid, to, documentId)
    }

    /** Forgets deletions of files that this phone never saw in Drive. */
    @Query("DELETE FROM drive_backups WHERE uid = :uid AND state = 'DELETE' AND driveFileId IS NULL")
    suspend fun forgetUnseenDeletions(uid: String)

    /** Ends a deletion that was carried out, unless the project was linked again meanwhile. */
    @Query("DELETE FROM drive_backups WHERE uid = :uid AND projectId = :projectId AND state = 'DELETE'")
    suspend fun deletionDone(uid: String, projectId: String)

    @Query("DELETE FROM drive_backups WHERE uid = :uid AND projectId = :projectId")
    suspend fun forget(uid: String, projectId: String)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDocument(document: PdfDocumentEntity): Long

    @Update
    suspend fun updateDocument(document: PdfDocumentEntity)

    /**
     * Adds a document restored from Drive, or changes the one that takes its file, together with the row
     * that says it is backed up: it must not be uploaded again. [unlink] are documents that only claimed to
     * be this project.
     */
    @Transaction
    suspend fun saveRestored(
        uid: String, projectId: String, document: PdfDocumentEntity, fingerprint: String, backup: DriveFile,
        unlink: List<Long> = emptyList()
    ): Long {
        unlink.forEach { setProjectOf(it, null) }
        val id = if (document.id == 0L) insertDocument(document) else document.id.also { updateDocument(document) }
        upsert(
            DriveBackupEntity(
                uid, projectId, id, fingerprint, backup.id, backup.md5, backup.lockHash, BackupState.DONE
            )
        )
        return id
    }
}

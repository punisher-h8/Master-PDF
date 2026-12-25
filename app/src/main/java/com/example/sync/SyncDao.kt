package com.example.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.example.data.PdfDocumentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_items")
    suspend fun all(): List<SyncItemEntity>

    @Query("SELECT * FROM sync_items WHERE kind = :kind AND localKey = :localKey")
    suspend fun find(kind: String, localKey: String): SyncItemEntity?

    /**
     * Updates by [SyncItemEntity.id]: to change a stored row, upsert a copy of it. A new object
     * (id 0) with the kind and key of a stored row changes nothing.
     */
    @Upsert
    suspend fun upsert(item: SyncItemEntity)

    /** Stores [change] applied to the row with this key, or to a new PENDING one. */
    suspend fun edit(kind: String, localKey: String, change: (SyncItemEntity) -> SyncItemEntity = { it }) {
        val row = find(kind, localKey) ?: SyncItemEntity(
            kind = kind, localKey = localKey, fingerprint = null, sentSha256 = null, state = "PENDING"
        )
        upsert(change(row).copy(updatedAt = System.currentTimeMillis()))
    }

    @Insert
    suspend fun insertDocument(document: PdfDocumentEntity): Long

    /**
     * Adds a document that came from the PC together with the rows that keep it from being sent back
     * or imported twice, so that neither a crash nor another pass ever sees one without the others.
     */
    @Transaction
    suspend fun insertFromPc(document: PdfDocumentEntity, fingerprint: String, pcFileId: String, sha256: String): Long {
        val id = insertDocument(document)
        linkToPc(id, fingerprint, pcFileId, sha256)
        return id
    }

    /** Notes that a document on the phone and a file of the PC are the same. */
    @Transaction
    suspend fun linkToPc(documentId: Long, fingerprint: String, pcFileId: String, sha256: String) {
        edit("PDF", documentId.toString()) { it.copy(state = "FROM_PC", fingerprint = fingerprint, sentSha256 = sha256) }
        edit("PC_PDF", pcFileId) { it.copy(state = "SYNCED", sentSha256 = sha256, linkedDocId = documentId) }
    }

    @Query("DELETE FROM sync_items WHERE id = :id")
    suspend fun delete(id: Long)

    /**
     * Forgets what this phone sent. What came from the PC stays known, so that it is neither
     * imported again nor sent back after linking again.
     */
    @Query("DELETE FROM sync_items WHERE kind IN ('PDF', 'PDF_COPY', 'IMAGE') AND state != 'FROM_PC'")
    suspend fun forgetPhoneItems()

    /** Starts over with [baseline] for the phone's side, all at once: half of it would send the other half. */
    @Transaction
    suspend fun replacePhoneItems(baseline: List<SyncItemEntity>) {
        forgetPhoneItems()
        baseline.forEach { upsert(it) }
    }

    @Query("SELECT COUNT(*) FROM sync_items WHERE kind IN ('PDF', 'PDF_COPY', 'IMAGE') AND state = 'PENDING'")
    suspend fun pendingCount(): Int

    /** Items that cannot be sent as they are now: too large, or not readable. */
    @Query("SELECT COUNT(*) FROM sync_items WHERE kind IN ('PDF', 'PDF_COPY', 'IMAGE') AND state = 'SKIPPED'")
    suspend fun skippedCount(): Int

    /** [pendingCount], again after every change. */
    @Query("SELECT COUNT(*) FROM sync_items WHERE kind IN ('PDF', 'PDF_COPY', 'IMAGE') AND state = 'PENDING'")
    fun pendingCountFlow(): Flow<Int>

    /** [skippedCount], again after every change. */
    @Query("SELECT COUNT(*) FROM sync_items WHERE kind IN ('PDF', 'PDF_COPY', 'IMAGE') AND state = 'SKIPPED'")
    fun skippedCountFlow(): Flow<Int>
}

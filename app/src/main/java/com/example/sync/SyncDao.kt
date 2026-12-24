package com.example.sync

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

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

    @Query("DELETE FROM sync_items")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM sync_items WHERE kind IN ('PDF', 'IMAGE') AND state = 'PENDING'")
    suspend fun pendingCount(): Int
}

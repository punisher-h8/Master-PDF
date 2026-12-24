package com.example.sync

/** A document or image on the phone as it is now. */
data class LocalItem(val kind: String, val localKey: String, val title: String, val fingerprint: String)

/** Decides what to upload, from the items on the phone and the registry of earlier passes. */
object SyncPlanner {

    /** The rows for what already exists at pairing time, which is not sent. */
    fun baseline(items: List<LocalItem>): List<SyncItemEntity> =
        items.map { newRow(it, "BASELINE").copy(fingerprint = it.fingerprint) }

    /** The items to upload: new, changed or still pending, but never one that came from the PC. */
    fun plan(items: List<LocalItem>, registry: List<SyncItemEntity>): List<LocalItem> {
        val rows = byKey(registry)
        return items.filter { item ->
            val row = rows[item.kind to item.localKey]
            row == null ||
                row.state != "FROM_PC" && (row.state == "PENDING" || row.fingerprint != item.fingerprint)
        }
    }

    /**
     * The row to store after an upload, or null on UNAUTHORIZED: the caller then stops and marks
     * the link broken. A network failure counts as BUSY.
     */
    fun afterUpload(row: SyncItemEntity?, item: LocalItem, result: UploadResult, sha: String): SyncItemEntity? {
        val current = row ?: newRow(item, "PENDING")
        val now = System.currentTimeMillis()
        return when (result) {
            UploadResult.SAVED, UploadResult.UNCHANGED ->
                current.copy(state = "SYNCED", fingerprint = item.fingerprint, sentSha256 = sha, updatedAt = now)
            // The old fingerprint stays, so that the next pass tries again.
            UploadResult.BUSY, UploadResult.REJECTED -> current.copy(state = "PENDING", updatedAt = now)
            UploadResult.UNAUTHORIZED -> null
        }
    }

    /** The row to store for an item that cannot be sent as it is. It is planned again once it changes. */
    fun skipped(row: SyncItemEntity?, item: LocalItem): SyncItemEntity =
        (row ?: newRow(item, "SKIPPED")).copy(
            state = "SKIPPED", fingerprint = item.fingerprint, updatedAt = System.currentTimeMillis()
        )

    /** The rows to store to send everything again, skipped items included, except what came from the PC. */
    fun allAsPending(items: List<LocalItem>, registry: List<SyncItemEntity>): List<SyncItemEntity> {
        val rows = byKey(registry)
        val now = System.currentTimeMillis()
        return items.mapNotNull { item ->
            val row = rows[item.kind to item.localKey] ?: newRow(item, "PENDING")
            if (row.state == "FROM_PC") null else row.copy(state = "PENDING", updatedAt = now)
        }
    }

    private fun byKey(registry: List<SyncItemEntity>) = registry.associateBy { it.kind to it.localKey }

    private fun newRow(item: LocalItem, state: String) = SyncItemEntity(
        kind = item.kind,
        localKey = item.localKey,
        fingerprint = null,
        sentSha256 = null,
        state = state
    )
}

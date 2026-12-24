package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncPlannerTest {

    private fun item(key: String, fingerprint: String = "1", kind: String = "PDF") =
        LocalItem(kind, key, "Title $key", fingerprint)

    private fun row(key: String, state: String, fingerprint: String? = "1", kind: String = "PDF") =
        SyncItemEntity(kind = kind, localKey = key, fingerprint = fingerprint, sentSha256 = null, state = state)

    @Test
    fun baseline_thenPlan_isEmpty() {
        val items = listOf(item("1"), item("2"), item("content://a", kind = "IMAGE"))
        val registry = SyncPlanner.baseline(items)
        assertEquals(listOf("BASELINE", "BASELINE", "BASELINE"), registry.map { it.state })
        assertEquals(listOf("1", "1", "1"), registry.map { it.fingerprint })
        assertEquals(items.map { it.kind to it.localKey }, registry.map { it.kind to it.localKey })
        assertEquals(emptyList<LocalItem>(), SyncPlanner.plan(items, registry))
    }

    @Test
    fun planner_newItemAfterPairing_uploaded() {
        val registry = SyncPlanner.baseline(listOf(item("a")))
        assertEquals(listOf(item("b")), SyncPlanner.plan(listOf(item("a"), item("b")), registry))
    }

    @Test
    fun planner_sameKeyOfAnotherKind_isAnotherItem() {
        val registry = listOf(row("7", "SYNCED", kind = "IMAGE"))
        assertEquals(listOf(item("7")), SyncPlanner.plan(listOf(item("7")), registry))
    }

    @Test
    fun planner_unchangedFingerprint_noUpload() {
        assertEquals(emptyList<LocalItem>(), SyncPlanner.plan(listOf(item("a")), listOf(row("a", "SYNCED"))))
    }

    @Test
    fun planner_changedBaselineItem_uploaded() {
        val changed = item("a", fingerprint = "2")
        assertEquals(listOf(changed), SyncPlanner.plan(listOf(changed), listOf(row("a", "BASELINE"))))
    }

    @Test
    fun planner_nullFingerprint_countsAsChanged() {
        val items = listOf(item("a"), item("i", kind = "IMAGE"))
        val registry = listOf(row("a", "SYNCED", null), row("i", "BASELINE", null, "IMAGE"))
        assertEquals(items, SyncPlanner.plan(items, registry))
    }

    @Test
    fun planner_fromPcNeverUploaded() {
        val items = listOf(item("a", fingerprint = "9"))
        assertEquals(emptyList<LocalItem>(), SyncPlanner.plan(items, listOf(row("a", "FROM_PC"))))
    }

    @Test
    fun planner_keepsPendingAfterFailure() {
        val before = row("a", "SYNCED").copy(id = 4, sentSha256 = "old", linkedDocId = 3, updatedAt = 0)
        val changed = item("a", fingerprint = "2")
        for (result in listOf(UploadResult.BUSY, UploadResult.REJECTED)) {
            val after = SyncPlanner.afterUpload(before, changed, result, "new")!!
            assertEquals(before.copy(state = "PENDING", updatedAt = after.updatedAt), after)
            assertEquals(listOf(changed), SyncPlanner.plan(listOf(changed), listOf(after)))
            // Even if the change was undone meanwhile.
            assertEquals(listOf(item("a")), SyncPlanner.plan(listOf(item("a")), listOf(after)))
        }
    }

    @Test
    fun planner_failureOfNewItem_createsPendingRowWithoutFingerprint() {
        for (result in listOf(UploadResult.BUSY, UploadResult.REJECTED)) {
            val after = SyncPlanner.afterUpload(null, item("a"), result, "sha")!!
            assertEquals(row("a", "PENDING", null).copy(updatedAt = after.updatedAt), after)
            assertEquals(listOf(item("a")), SyncPlanner.plan(listOf(item("a")), listOf(after)))
        }
    }

    @Test
    fun planner_deletedPendingItem_notSent() {
        assertEquals(emptyList<LocalItem>(), SyncPlanner.plan(emptyList(), listOf(row("a", "PENDING", null))))
    }

    @Test
    fun planner_success_marksSynced() {
        val changed = item("a", fingerprint = "2")
        for (result in listOf(UploadResult.SAVED, UploadResult.UNCHANGED)) {
            val before = row("a", "PENDING").copy(id = 4, updatedAt = 0)
            val after = SyncPlanner.afterUpload(before, changed, result, "sha")!!
            assertEquals(
                before.copy(state = "SYNCED", fingerprint = "2", sentSha256 = "sha", updatedAt = after.updatedAt),
                after
            )

            val first = SyncPlanner.afterUpload(null, changed, result, "sha")!!
            assertEquals(
                row("a", "SYNCED", "2").copy(sentSha256 = "sha", updatedAt = first.updatedAt),
                first
            )
        }
    }

    @Test
    fun planner_skippedItem_waitsForAChange_orForARequest() {
        val items = listOf(item("a"))
        val skipped = SyncPlanner.skipped(row("a", "PENDING", "0").copy(id = 4), item("a"))
        assertEquals(row("a", "SKIPPED").copy(id = 4, updatedAt = skipped.updatedAt), skipped)
        assertEquals(emptyList<LocalItem>(), SyncPlanner.plan(items, listOf(skipped)))
        val changed = item("a", fingerprint = "2")
        assertEquals(listOf(changed), SyncPlanner.plan(listOf(changed), listOf(skipped)))
        assertEquals(listOf("PENDING"), SyncPlanner.allAsPending(items, listOf(skipped)).map { it.state })
    }

    @Test
    fun planner_unauthorized_returnsNull() {
        assertNull(SyncPlanner.afterUpload(null, item("a"), UploadResult.UNAUTHORIZED, "sha"))
        assertNull(SyncPlanner.afterUpload(row("a", "PENDING"), item("a"), UploadResult.UNAUTHORIZED, "sha"))
    }

    @Test
    fun allAsPending_skipsFromPc() {
        val items = listOf(item("base"), item("synced"), item("pc"), item("new"))
        val registry = listOf(
            row("base", "BASELINE").copy(id = 1),
            row("synced", "SYNCED").copy(id = 2, sentSha256 = "s"),
            row("pc", "FROM_PC").copy(id = 3),
            row("deleted", "SYNCED").copy(id = 4)
        )
        val marked = SyncPlanner.allAsPending(items, registry)
        assertEquals(listOf("base", "synced", "new"), marked.map { it.localKey })
        assertEquals(listOf("PENDING", "PENDING", "PENDING"), marked.map { it.state })
        // Existing rows keep their id, so that the upsert updates them.
        assertEquals(listOf(1L, 2L, 0L), marked.map { it.id })
        assertNull(marked.last().fingerprint)
        assertEquals("s", marked[1].sentSha256)
        assertEquals(
            listOf(item("base"), item("synced"), item("new")),
            SyncPlanner.plan(items, marked + registry[2])
        )
    }
}

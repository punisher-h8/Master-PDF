package com.example.ui.screens

import android.net.Uri
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import java.util.UUID

// The changes to the list of scanned pages, shared by both scanner screens. All pure.

/** How a page is filtered, without its crop and rotation. */
data class ScanLook(val filterMode: ScanFilterMode, val intensity: Int, val sharpen: Int)

val ScannedPageItem.look: ScanLook get() = ScanLook(filterMode, filterIntensityPercent, sharpenPercent)

fun ScannedPageItem.withLook(look: ScanLook): ScannedPageItem =
    copy(filterMode = look.filterMode, filterIntensityPercent = look.intensity, sharpenPercent = look.sharpen)

/** Every page gets the look of the page [sourceId]; unchanged if there is no such page. */
fun List<ScannedPageItem>.applyLookToAll(sourceId: String): List<ScannedPageItem> {
    val look = firstOrNull { it.id == sourceId }?.look ?: return this
    return map { it.withLook(look) }
}

fun List<ScannedPageItem>.looksById(): Map<String, ScanLook> = associate { it.id to it.look }

/** The looks of [before] again; pages that are not in it stay as they are. */
fun List<ScannedPageItem>.restoreLooks(before: Map<String, ScanLook>): List<ScannedPageItem> =
    map { page -> before[page.id]?.let { page.withLook(it) } ?: page }

/**
 * Takes back "apply [applied] to all": a page whose look was changed again since then keeps
 * that newer look.
 */
fun List<ScannedPageItem>.undoApplyLook(applied: ScanLook, before: Map<String, ScanLook>): List<ScannedPageItem> {
    val untouched = filter { it.look == applied }.mapTo(HashSet()) { it.id }
    return restoreLooks(before.filterKeys { it in untouched })
}

/** The crop found for an imported photo (null = none was looked for). */
fun ScannedPageItem.withImportCrop(found: ImportCrop?): ScannedPageItem =
    if (found == null) this else copy(crop = found.quad, cropNeedsReview = found.needsReview)

/** The user applied the crop dialog ([quad] null = the whole image): nothing left to check. */
fun ScannedPageItem.withCrop(quad: CropQuad?): ScannedPageItem = copy(crop = quad, cropNeedsReview = false)

/**
 * Page [id] with a new photo: same place and look; rotation and crop start again. Unchanged if
 * there is no such page.
 */
fun List<ScannedPageItem>.replacePhoto(id: String, uri: Uri): List<ScannedPageItem> = map {
    if (it.id == id) it.copy(uri = uri, rotationDegrees = 0, crop = null, cropNeedsReview = false) else it
}

/** The list after a retake, and the page that has the new photo ([added]: it is a new one). */
data class Retaken(val pages: List<ScannedPageItem>, val pageId: String, val added: Boolean)

/** [replacePhoto]; if the page is gone meanwhile, the photo is a new last page with [look]. */
fun List<ScannedPageItem>.retake(id: String, uri: Uri, look: ScanLook): Retaken {
    if (any { it.id == id }) return Retaken(replacePhoto(id, uri), id, added = false)
    val page = ScannedPageItem(id = UUID.randomUUID().toString(), uri = uri).withLook(look)
    return Retaken(this + page, page.id, added = true)
}

/** The page [id] at [toIndex] (clamped); the others keep their order. */
fun List<ScannedPageItem>.movePage(id: String, toIndex: Int): List<ScannedPageItem> {
    val page = firstOrNull { it.id == id } ?: return this
    val others = filter { it.id != id }
    return others.toMutableList().apply { add(toIndex.coerceIn(0, others.size), page) }
}

fun List<ScannedPageItem>.deletePages(ids: Set<String>): List<ScannedPageItem> = filter { it.id !in ids }

/** Deleted pages with the index each had, in that order. */
data class DeletedPages(val entries: List<Pair<Int, ScannedPageItem>>)

/** What [deletePages] of the same [ids] takes away. */
fun List<ScannedPageItem>.deletedBy(ids: Set<String>): DeletedPages =
    DeletedPages(mapIndexedNotNull { index, page -> if (page.id in ids) index to page else null })

/** Every deleted page back at its old index (clamped), unless a page with its id is there. */
fun List<ScannedPageItem>.restoreDeleted(deleted: DeletedPages): List<ScannedPageItem> {
    val restored = toMutableList()
    for ((index, page) in deleted.entries) {
        if (restored.none { it.id == page.id }) restored.add(index.coerceIn(0, restored.size), page)
    }
    return restored
}

/**
 * Where the open page is after a change of the list: the same page, or if it is gone the nearest
 * page that followed it, or else the last page (0 in an empty list).
 */
fun activeIndexAfter(before: List<ScannedPageItem>, activeIndex: Int, after: List<ScannedPageItem>): Int {
    val places = after.withIndex().associate { (index, page) -> page.id to index }
    return before.drop(activeIndex.coerceAtLeast(0)).firstNotNullOfOrNull { places[it.id] }
        ?: after.lastIndex.coerceAtLeast(0)
}

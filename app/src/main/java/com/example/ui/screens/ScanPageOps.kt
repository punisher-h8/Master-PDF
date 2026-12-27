package com.example.ui.screens

import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem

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

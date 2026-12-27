package com.example.ui

import android.net.Uri
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.screens.DeletedPages
import com.example.ui.screens.ImportCrop
import com.example.ui.screens.ScanLook
import com.example.ui.screens.activeIndexAfter
import com.example.ui.screens.applyLookToAll
import com.example.ui.screens.deletePages
import com.example.ui.screens.deletedBy
import com.example.ui.screens.look
import com.example.ui.screens.looksById
import com.example.ui.screens.movePage
import com.example.ui.screens.previewKey
import com.example.ui.screens.replacePhoto
import com.example.ui.screens.retake
import com.example.ui.screens.restoreDeleted
import com.example.ui.screens.restoreLooks
import com.example.ui.screens.undoApplyLook
import com.example.ui.screens.withCrop
import com.example.ui.screens.withImportCrop
import com.example.ui.screens.withLook
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pure changes to the list of scanned pages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanPageOpsTest {

    private val quad = CropQuad(CropPoint(0.1f, 0.1f), CropPoint(0.9f, 0.1f), CropPoint(0.9f, 0.9f), CropPoint(0.1f, 0.9f))

    private fun page(id: String, mode: ScanFilterMode, intensity: Int, sharpen: Int) = ScannedPageItem(
        id = id, uri = Uri.parse("file:///$id"), rotationDegrees = 90, filterMode = mode,
        filterIntensityPercent = intensity, sharpenPercent = sharpen, crop = quad, cropNeedsReview = true
    )

    private val a = page("a", ScanFilterMode.CLEAN, 100, 0)
    private val b = page("b", ScanFilterMode.NATURAL, 40, 30)
    private val c = page("c", ScanFilterMode.ORIGINAL, 70, 10)
    private val pages = listOf(a, b, c)
    private val lookOfB = ScanLook(ScanFilterMode.NATURAL, 40, 30)

    @Test
    fun lookAndWithLook() {
        assertEquals(lookOfB, b.look)
        assertEquals(a.copy(filterMode = ScanFilterMode.NATURAL, filterIntensityPercent = 40, sharpenPercent = 30), a.withLook(lookOfB))
    }

    @Test
    fun apply_changesOnlyTheThreeLookFields() {
        assertEquals(listOf(a.withLook(lookOfB), b, c.withLook(lookOfB)), pages.applyLookToAll("b"))
    }

    @Test
    fun apply_unknownIdAndOnePage_areUnchanged() {
        assertEquals(pages, pages.applyLookToAll("nope"))
        assertEquals(listOf(a), listOf(a).applyLookToAll("a"))
        assertEquals(emptyList<ScannedPageItem>(), emptyList<ScannedPageItem>().applyLookToAll("a"))
    }

    @Test
    fun restore_putsOldLooksBack_leavesNewPages_ignoresDeletedOnes() {
        val before = pages.looksById()
        val added = page("d", ScanFilterMode.CLEAN_GRAY, 5, 5)
        // Since the apply: b deleted, d added, a moved to the end and rotated.
        val later = pages.applyLookToAll("b").let { listOf(it[2], added, it[0].copy(rotationDegrees = 180)) }
        assertEquals(listOf(c, added, a.copy(rotationDegrees = 180)), later.restoreLooks(before))
    }

    @Test
    fun undo_leavesAPageWhoseLookWasChangedSince() {
        val before = pages.looksById()
        val edited = a.withLook(ScanLook(ScanFilterMode.CLEAN_GRAY, 1, 2))
        val later = pages.applyLookToAll("b").map { if (it.id == "a") edited else it }
        assertEquals(listOf(edited, b, c), later.undoApplyLook(lookOfB, before))
    }

    @Test
    fun importCrop_andAppliedCrop() {
        val plain = a.copy(crop = null, cropNeedsReview = false)
        assertEquals(plain, plain.withImportCrop(null))
        assertEquals(plain.copy(crop = quad), plain.withImportCrop(ImportCrop(quad, false)))
        assertEquals(plain.copy(cropNeedsReview = true), plain.withImportCrop(ImportCrop(null, true)))
        // Applying the crop dialog, also with the full page (null), clears the mark.
        assertEquals(plain, a.withCrop(null))
        assertEquals(plain.copy(crop = quad), a.withCrop(quad))
    }

    // ---- order, delete, restore ----

    @Test
    fun move_toFirstLastSameAndOutOfRange() {
        assertEquals(listOf(c, a, b), pages.movePage("c", 0))
        assertEquals(listOf(b, c, a), pages.movePage("a", 2))
        assertEquals(listOf(b, a, c), pages.movePage("a", 1))
        assertEquals(pages, pages.movePage("b", 1))
        assertEquals(listOf(b, a, c), pages.movePage("b", -5))
        assertEquals(listOf(a, c, b), pages.movePage("b", 99))
        assertEquals(pages, pages.movePage("nope", 0))
        assertEquals(emptyList<ScannedPageItem>(), emptyList<ScannedPageItem>().movePage("a", 0))
    }

    @Test
    fun delete_someAllAndNone() {
        assertEquals(listOf(b), pages.deletePages(setOf("a", "c", "nope")))
        assertEquals(emptyList<ScannedPageItem>(), pages.deletePages(setOf("a", "b", "c")))
        assertEquals(pages, pages.deletePages(emptySet()))
        assertEquals(DeletedPages(listOf(0 to a, 2 to c)), pages.deletedBy(setOf("c", "a", "nope")))
    }

    @Test
    fun restore_putsPagesBackAtTheirPlaces() {
        for (ids in listOf(setOf("a"), setOf("b", "c"), setOf("a", "c"), setOf("a", "b", "c"), emptySet())) {
            assertEquals(pages, pages.deletePages(ids).restoreDeleted(pages.deletedBy(ids)))
        }
    }

    @Test
    fun restore_keepsLaterChanges_clampsAndNeverDuplicates() {
        val d = page("d", ScanFilterMode.CLEAN_GRAY, 5, 5)
        val editedB = b.copy(rotationDegrees = 180)
        val deleted = pages.deletedBy(setOf("a", "c"))
        // Since the delete: b rotated, d added in front.
        assertEquals(listOf(a, d, c, editedB), listOf(d, editedB).restoreDeleted(deleted))
        // Since the delete: b deleted too.
        assertEquals(listOf(a, c), emptyList<ScannedPageItem>().restoreDeleted(deleted))
        // a is there already.
        val present = a.copy(rotationDegrees = 0)
        assertEquals(listOf(present, b, c), listOf(present, b).restoreDeleted(deleted))
    }

    @Test
    fun activeIndex_followsThePage() {
        assertEquals(2, activeIndexAfter(pages, 0, listOf(b, c, a)))
        assertEquals("deleted: the next page", 0, activeIndexAfter(pages, 0, listOf(b, c)))
        assertEquals("deleted: the next page that is left", 0, activeIndexAfter(pages, 0, listOf(c)))
        assertEquals("the last one deleted", 1, activeIndexAfter(pages, 2, listOf(a, b)))
        assertEquals(0, activeIndexAfter(pages, 1, emptyList()))
        assertEquals(2, activeIndexAfter(emptyList(), 0, pages))
        assertEquals(2, activeIndexAfter(pages, 9, pages))
    }

    // ---- retake ----

    private val shot = Uri.parse("file:///new")
    private val retakenA = a.copy(uri = shot, rotationDegrees = 0, crop = null, cropNeedsReview = false)

    @Test
    fun replacePhoto_keepsIdPlaceAndLook_startsRotationAndCropAgain() {
        assertEquals(listOf(retakenA, b, c), pages.replacePhoto("a", shot))
        assertEquals(pages, pages.replacePhoto("nope", shot))
        assertEquals(emptyList<ScannedPageItem>(), emptyList<ScannedPageItem>().replacePhoto("a", shot))
    }

    @Test
    fun retake_replaces_orAddsAtTheEndWhenThePageIsGone() {
        val replaced = pages.retake("a", shot, lookOfB)
        assertEquals(listOf(retakenA, b, c), replaced.pages)
        assertEquals("a", replaced.pageId)
        assertEquals(false, replaced.added)

        val gone = listOf(b, c).retake("a", shot, lookOfB)
        assertEquals(true, gone.added)
        assertEquals(listOf(b, c), gone.pages.dropLast(1))
        val new = gone.pages.last()
        assertEquals(ScannedPageItem(gone.pageId, shot).withLook(lookOfB), new)
        assertEquals(false, gone.pageId in listOf("a", "b", "c"))
    }

    // ---- what a thumbnail is kept under ----

    @Test
    fun thumbnailKey_changesWithThePicture_only() {
        val changed = listOf(
            a.copy(uri = Uri.parse("file:///other")), a.copy(crop = null), a.copy(rotationDegrees = 180),
            a.copy(filterMode = ScanFilterMode.NATURAL), a.copy(filterIntensityPercent = 99), a.copy(sharpenPercent = 1)
        )
        assertEquals(changed.size + 1, (changed + a).map { it.previewKey() }.toSet().size)
        assertEquals(a.previewKey(), pages.movePage("a", 2).last().previewKey())
        assertEquals("the mark is not in the picture", a.previewKey(), a.copy(cropNeedsReview = false).previewKey())
    }
}

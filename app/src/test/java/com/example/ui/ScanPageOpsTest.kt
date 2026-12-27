package com.example.ui

import android.net.Uri
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.screens.ImportCrop
import com.example.ui.screens.ScanLook
import com.example.ui.screens.applyLookToAll
import com.example.ui.screens.look
import com.example.ui.screens.looksById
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
}

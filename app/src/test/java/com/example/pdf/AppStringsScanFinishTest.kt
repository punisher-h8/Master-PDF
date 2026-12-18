package com.example.pdf

import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsScanFinishTest {

    private fun texts(s: AppStrings): List<String> = listOf(
        s.scanFinishTitle(),
        s.scanDoneBtn(3),
        s.scanFormatPdf(),
        s.scanFormatImages(),
        s.scanSaveToLibrary(),
        s.scanSaveToGallery(),
        s.scanShareBtn(),
        s.scanGallerySaved(3),
        s.scanNothingToExport()
    )

    @Test
    fun `all finish-sheet strings are non-blank in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            texts(strings).forEach { assertTrue(it.isNotBlank()) }
        }
    }

    @Test
    fun `count-bearing strings contain the count in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            assertTrue(strings.scanDoneBtn(3).contains("3"))
            assertTrue(strings.scanGallerySaved(3).contains("3"))
        }
    }

    @Test
    fun `gallery saved message is pluralized in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            for (n in listOf(1, 2, 3, 11)) assertTrue(strings.scanGallerySaved(n).isNotBlank())
            assertTrue(strings.scanGallerySaved(3).contains("3"))
            assertTrue(strings.scanGallerySaved(11).contains("11"))
            assertNotEquals(strings.scanGallerySaved(1), strings.scanGallerySaved(3))
            assertNotEquals(strings.scanGallerySaved(2), strings.scanGallerySaved(3))
            assertNotEquals(strings.scanGallerySaved(3), strings.scanGallerySaved(11))
        }
        assertTrue(EnglishStrings.scanGallerySaved(1).contains("1 image saved"))
        assertTrue(EnglishStrings.scanGallerySaved(2).contains("2 images saved"))
    }

    @Test
    fun `share failure string is non-blank and differs between languages`() {
        assertTrue(ArabicStrings.scanShareFailed().isNotBlank())
        assertNotEquals(EnglishStrings.scanShareFailed(), ArabicStrings.scanShareFailed())
    }

    @Test
    fun `arabic and english text differ for every finish-sheet string`() {
        val ar = texts(ArabicStrings)
        val en = texts(EnglishStrings)
        for (i in ar.indices) assertNotEquals(en[i], ar[i])
    }
}

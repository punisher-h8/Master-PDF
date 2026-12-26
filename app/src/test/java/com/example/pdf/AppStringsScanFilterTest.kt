package com.example.pdf

import com.example.data.ScanFilterMode
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsScanFilterTest {

    @Test
    fun `the two new filter modes have distinct non-blank labels in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            val shadow = strings.scanFilterLabel(ScanFilterMode.SHADOW_REMOVAL)
            val auto = strings.scanFilterLabel(ScanFilterMode.AUTO_ENHANCE)
            assertTrue(shadow.isNotBlank())
            assertTrue(auto.isNotBlank())
            assertNotEquals(shadow, auto)
        }
    }

    @Test
    fun `the new slider strings are non-blank in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            assertTrue(strings.scanIntensityLabel().isNotBlank())
            assertTrue(strings.scanSharpenLabel().isNotBlank())
            assertTrue(strings.scanSharpenDisabledHint().isNotBlank())
        }
    }

    @Test
    fun `the clean filter labels are non-blank and distinct in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            val clean = strings.scanFilterLabel(ScanFilterMode.CLEAN)
            val cleanGray = strings.scanFilterLabel(ScanFilterMode.CLEAN_GRAY)
            assertTrue(clean.isNotBlank())
            assertTrue(cleanGray.isNotBlank())
            assertNotEquals(clean, cleanGray)
        }
        assertEquals("Clean", EnglishStrings.scanFilterLabel(ScanFilterMode.CLEAN))
        assertEquals("Clean Gray", EnglishStrings.scanFilterLabel(ScanFilterMode.CLEAN_GRAY))
        assertEquals("نظيف", ArabicStrings.scanFilterLabel(ScanFilterMode.CLEAN))
        assertEquals("نظيف رمادي", ArabicStrings.scanFilterLabel(ScanFilterMode.CLEAN_GRAY))
    }

    @Test
    fun `the natural filter label is non-blank and distinct from the clean ones in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            val natural = strings.scanFilterLabel(ScanFilterMode.NATURAL)
            assertTrue(natural.isNotBlank())
            assertNotEquals(natural, strings.scanFilterLabel(ScanFilterMode.CLEAN))
            assertNotEquals(natural, strings.scanFilterLabel(ScanFilterMode.CLEAN_GRAY))
        }
        assertEquals("Natural", EnglishStrings.scanFilterLabel(ScanFilterMode.NATURAL))
        assertEquals("طبيعي", ArabicStrings.scanFilterLabel(ScanFilterMode.NATURAL))
    }

    @Test
    fun `the compare strings are non-blank and exact in both languages`() {
        for (strings in listOf(ArabicStrings, EnglishStrings)) {
            assertTrue(strings.scanCompareHold.isNotBlank())
            assertTrue(strings.scanCompareToggleAction.isNotBlank())
            assertTrue(strings.scanCompareOriginal.isNotBlank())
        }
        assertEquals("Hold to show the original", EnglishStrings.scanCompareHold)
        assertEquals("Original", EnglishStrings.scanCompareOriginal)
        assertEquals("اضغط مطولًا لعرض الأصلي", ArabicStrings.scanCompareHold)
        assertEquals("الأصلي", ArabicStrings.scanCompareOriginal)
    }
}

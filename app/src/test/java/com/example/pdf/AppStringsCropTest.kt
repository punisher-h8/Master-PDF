package com.example.pdf

import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsCropTest {

    @Test
    fun `the crop strings are right in both languages`() {
        assertEquals("قص", ArabicStrings.scanCropBtn())
        assertEquals("Crop", EnglishStrings.scanCropBtn())
        assertEquals("تلقائي", ArabicStrings.scanCropAuto())
        assertEquals("Auto", EnglishStrings.scanCropAuto())
        assertEquals("إعادة الضبط", ArabicStrings.scanCropReset())
        assertEquals("Reset", EnglishStrings.scanCropReset())
        assertEquals("تطبيق", ArabicStrings.scanCropApply())
        assertEquals("Apply", EnglishStrings.scanCropApply())
        assertEquals("اسحب الزوايا الأربع إلى حواف الورقة", ArabicStrings.scanCropHint())
        assertEquals("Drag the four corners to the edges of the page", EnglishStrings.scanCropHint())
    }
}

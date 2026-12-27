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
        assertEquals("تعذّر فتح هذه الصورة", ArabicStrings.scanCropUnreadable())
        assertEquals("This image could not be opened", EnglishStrings.scanCropUnreadable())
    }

    @Test
    fun `every corner has its own spoken name in both languages`() {
        assertEquals("الزاوية العلوية اليسرى", ArabicStrings.scanCropTopLeft())
        assertEquals("الزاوية العلوية اليمنى", ArabicStrings.scanCropTopRight())
        assertEquals("الزاوية السفلية اليمنى", ArabicStrings.scanCropBottomRight())
        assertEquals("الزاوية السفلية اليسرى", ArabicStrings.scanCropBottomLeft())
        assertEquals("Top left corner", EnglishStrings.scanCropTopLeft())
        assertEquals("Top right corner", EnglishStrings.scanCropTopRight())
        assertEquals("Bottom right corner", EnglishStrings.scanCropBottomRight())
        assertEquals("Bottom left corner", EnglishStrings.scanCropBottomLeft())
    }

    @Test
    fun `the strings for many pages are right in both languages`() {
        assertEquals("تطبيق على كل الصفحات", ArabicStrings.scanApplyToAll())
        assertEquals("Apply to all pages", EnglishStrings.scanApplyToAll())
        assertEquals("تم التطبيق على كل الصفحات", ArabicStrings.scanAppliedToAll())
        assertEquals("Applied to all pages", EnglishStrings.scanAppliedToAll())
        assertEquals("لم نتأكد من حواف الورقة. راجع القص", ArabicStrings.scanCropReview())
        assertEquals("Page edges not found. Check the crop", EnglishStrings.scanCropReview())
    }

    @Test
    fun `the page grid strings are right in both languages`() {
        assertEquals("كل الصفحات", ArabicStrings.scanAllPages())
        assertEquals("All pages", EnglishStrings.scanAllPages())
        assertEquals("تحديد", ArabicStrings.scanSelectPages())
        assertEquals("Select", EnglishStrings.scanSelectPages())
        assertEquals("إغلاق", ArabicStrings.scanCloseGrid())
        assertEquals("Close", EnglishStrings.scanCloseGrid())
        assertEquals("المحدد: 3", ArabicStrings.scanSelectedCount(3))
        assertEquals("3 selected", EnglishStrings.scanSelectedCount(3))
        assertEquals("نقل إلى موضع أسبق", ArabicStrings.scanMoveEarlier())
        assertEquals("Move earlier", EnglishStrings.scanMoveEarlier())
        assertEquals("نقل إلى موضع لاحق", ArabicStrings.scanMoveLater())
        assertEquals("Move later", EnglishStrings.scanMoveLater())
        assertEquals("تم حذف صفحة واحدة", ArabicStrings.scanPagesDeleted(1))
        assertEquals("تم حذف صفحتين", ArabicStrings.scanPagesDeleted(2))
        assertEquals("تم حذف 3 صفحات", ArabicStrings.scanPagesDeleted(3))
        assertEquals("تم حذف 11 صفحة", ArabicStrings.scanPagesDeleted(11))
        assertEquals("1 page deleted", EnglishStrings.scanPagesDeleted(1))
        assertEquals("2 pages deleted", EnglishStrings.scanPagesDeleted(2))
    }

    @Test
    fun `the retake string is right in both languages`() {
        assertEquals("إعادة تصوير", ArabicStrings.scanRetake())
        assertEquals("Retake", EnglishStrings.scanRetake())
        assertEquals("تعذّر التقاط الصورة", ArabicStrings.scanCaptureFailed())
        assertEquals("Could not take the photo", EnglishStrings.scanCaptureFailed())
    }
}

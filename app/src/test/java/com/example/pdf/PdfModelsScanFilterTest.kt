package com.example.pdf

import android.net.Uri
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfModelsScanFilterTest {

    @Test
    fun `new filter modes exist with expected labels`() {
        assertEquals("Shadow Clean", ScanFilterMode.SHADOW_REMOVAL.label)
        assertEquals("Auto Enhance", ScanFilterMode.AUTO_ENHANCE.label)
    }

    @Test
    fun `scanned page item defaults to full intensity and no sharpen`() {
        val item = ScannedPageItem(id = "1", uri = Uri.parse("content://test/1"))
        assertEquals(100, item.filterIntensityPercent)
        assertEquals(0, item.sharpenPercent)
    }

    @Test
    fun `clean modes are the last two entries and the default page filter`() {
        val all = ScanFilterMode.entries
        assertEquals(ScanFilterMode.CLEAN, all[all.size - 2])
        assertEquals(ScanFilterMode.CLEAN_GRAY, all[all.size - 1])
        val item = ScannedPageItem(id = "1", uri = Uri.parse("content://test/1"))
        assertEquals(ScanFilterMode.CLEAN, item.filterMode)
    }
}

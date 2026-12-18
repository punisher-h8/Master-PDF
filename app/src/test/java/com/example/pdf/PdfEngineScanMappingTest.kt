package com.example.pdf

import android.net.Uri
import com.example.data.ScanFilterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric only because android.net.Uri.parse throws "not mocked" under a plain JVM
// unit test in this project (no isReturnDefaultValues = true is configured); the function
// under test is otherwise pure and holds no other Android dependency.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineScanMappingTest {

    @Test
    fun `maps each uri to a page with the given filter and zero rotation`() {
        val uris = listOf(Uri.parse("content://example/1"), Uri.parse("content://example/2"))
        val items = PdfEngine.mapScanPagesToItems(uris, ScanFilterMode.MAGIC_SCAN)
        assertEquals(2, items.size)
        items.forEachIndexed { index, item ->
            assertEquals(uris[index], item.uri)
            assertEquals(0, item.rotationDegrees)
            assertEquals(ScanFilterMode.MAGIC_SCAN, item.filterMode)
        }
    }

    @Test
    fun `preserves input order`() {
        val first = Uri.parse("content://example/1")
        val second = Uri.parse("content://example/2")
        val items = PdfEngine.mapScanPagesToItems(listOf(first, second), ScanFilterMode.ORIGINAL)
        assertEquals(first, items[0].uri)
        assertEquals(second, items[1].uri)
    }

    @Test
    fun `empty input returns empty output`() {
        assertEquals(emptyList<Any>(), PdfEngine.mapScanPagesToItems(emptyList(), ScanFilterMode.GRAYSCALE))
    }

    @Test
    fun `each item gets a distinct id`() {
        val uris = listOf(Uri.parse("content://example/1"), Uri.parse("content://example/2"))
        val items = PdfEngine.mapScanPagesToItems(uris, ScanFilterMode.MAGIC_SCAN)
        assertTrue(items[0].id != items[1].id)
    }
}

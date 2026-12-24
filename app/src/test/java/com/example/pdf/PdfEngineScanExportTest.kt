package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.PageSizePreset
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineScanExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun goodPage(name: String): ScannedPageItem {
        val file = File(context.cacheDir, "$name.png")
        val bmp = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(200, 120, 40))
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return ScannedPageItem(id = name, uri = Uri.fromFile(file), filterMode = ScanFilterMode.ORIGINAL)
    }

    private fun badPage(): ScannedPageItem =
        ScannedPageItem(id = "bad", uri = Uri.fromFile(File("/nonexistent/x.png")))

    @Test
    fun `scanImageFileName numbers pages and sanitizes the title`() {
        val name = PdfEngine.scanImageFileName("a/b:c", 2)
        assertFalse(name.contains('/'))
        assertFalse(name.contains(':'))
        assertTrue(name.endsWith("_2.jpg"))
        assertEquals("تقرير_1.jpg", PdfEngine.scanImageFileName("تقرير", 1))
        assertEquals("Scan_1.jpg", PdfEngine.scanImageFileName("   ", 1))
    }

    @Test
    fun `gallery export saves one image per readable page in order`() {
        val pages = listOf(goodPage("g1"), goodPage("g2"), goodPage("g3"))
        val names = mutableListOf<String>()
        val n = PdfEngine.exportScannedImagesToGallery(context, "T", pages) { _, name -> names.add(name); name }
        assertEquals(3, n)
        assertEquals(listOf("T_1.jpg", "T_2.jpg", "T_3.jpg"), names)
    }

    @Test
    fun `gallery export skips unreadable pages and numbers without gaps`() {
        val pages = listOf(goodPage("s1"), badPage(), goodPage("s2"))
        val names = mutableListOf<String>()
        val n = PdfEngine.exportScannedImagesToGallery(context, "T", pages) { _, name -> names.add(name); name }
        assertEquals(2, n)
        assertEquals(listOf("T_1.jpg", "T_2.jpg"), names)
    }

    @Test
    fun `gallery export counts earlier saves when a later save throws`() {
        val pages = listOf(goodPage("t1"), goodPage("t2"), goodPage("t3"))
        val n = PdfEngine.exportScannedImagesToGallery(context, "T", pages) { _, name ->
            if (name == "T_2.jpg") throw IllegalStateException("boom")
            name
        }
        assertEquals(2, n)
    }

    @Test
    fun `gallery export reports the key of every image that was saved`() {
        val pages = listOf(goodPage("k1"), goodPage("k2"), goodPage("k3"))
        val keys = mutableListOf<String>()
        val n = PdfEngine.exportScannedImagesToGallery(context, "T", pages, onImageSaved = { keys.add(it) }) { _, name ->
            if (name == "T_2.jpg") null else "key of $name"
        }
        assertEquals(2, n)
        assertEquals(listOf("key of T_1.jpg", "key of T_3.jpg"), keys)
    }

    @Test
    fun `gallery export returns zero when every page is unreadable`() {
        val names = mutableListOf<String>()
        val n = PdfEngine.exportScannedImagesToGallery(context, "T", listOf(badPage(), badPage())) { _, name ->
            names.add(name); name
        }
        assertEquals(0, n)
        assertTrue(names.isEmpty())
    }

    @Test
    fun `share image files are decodable jpegs named by page`() {
        val files = PdfEngine.createScannedImageFilesForShare(context, "T", listOf(goodPage("i1"), goodPage("i2")))
        assertEquals(listOf("T_1.jpg", "T_2.jpg"), files.map { it.name })
        files.forEach { assertNotNull(BitmapFactory.decodeFile(it.absolutePath)) }
    }

    @Test
    fun `share image files returns empty when nothing is readable`() {
        assertTrue(PdfEngine.createScannedImageFilesForShare(context, "T", listOf(badPage())).isEmpty())
    }

    // Robolectric cannot run android.graphics.pdf.PdfDocument (startPage reports "closed"), so the
    // PDF share tests inject the page writer; page decoding/skipping still runs for real.
    private fun fakeWriter(pages: List<ScannedPageItem>): (File) -> Int = { out ->
        val n = PdfEngine.forEachProcessedScanPage(context, pages) { _, _ -> }
        if (n > 0) out.writeText("pdf pages=$n")
        n
    }

    @Test
    fun `share pdf is written under shared_pdfs and counts only readable pages`() {
        val pages = listOf(goodPage("p1"), badPage(), goodPage("p2"))
        val file = PdfEngine.createScannedPdfForShare(context, "Doc", pages, PageSizePreset.A4, fakeWriter(pages))
        assertNotNull(file)
        assertTrue(file!!.exists())
        assertEquals("shared_pdfs", file.parentFile!!.name)
        assertEquals("Doc.pdf", file.name)
        assertEquals("pdf pages=2", file.readText())
    }

    @Test
    fun `share pdf returns null when nothing is readable`() {
        val pages = listOf(badPage())
        assertNull(PdfEngine.createScannedPdfForShare(context, "Doc", pages, PageSizePreset.A4, fakeWriter(pages)))
    }

    @Test
    fun `blank title share pdf falls back to Scanned_Document`() {
        val pages = listOf(goodPage("b1"))
        val file = PdfEngine.createScannedPdfForShare(context, "  ", pages, PageSizePreset.A4, fakeWriter(pages))
        assertNotNull(file)
        assertTrue(file!!.name.startsWith("Scanned_Document"))
    }
}

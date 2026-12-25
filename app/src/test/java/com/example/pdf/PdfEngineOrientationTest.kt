package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfEngineOrientationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    // FileProvider cannot resolve its roots under Robolectric on Windows, so the tests hand in
    // a file-to-Uri function instead; production uses the default (FileProvider).
    private suspend fun normalize(uri: Uri): Uri =
        PdfEngine.normalizeImportedImage(context, uri) { Uri.fromFile(it) }

    private val red = Color.RED
    private val green = Color.GREEN
    private val blue = Color.BLUE
    private val yellow = Color.YELLOW

    private fun quadrants(w: Int = 40, h: Int = 20): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) {
            val left = x < w / 2
            val top = y < h / 2
            bmp.setPixel(x, y, if (top) (if (left) red else green) else (if (left) blue else yellow))
        }
        return bmp
    }

    private fun jpegFile(name: String, bmp: Bitmap, orientation: Int?): File {
        val file = File(context.cacheDir, name)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        if (orientation != null) {
            val exif = ExifInterface(file.absolutePath)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            exif.saveAttributes()
        }
        return file
    }

    private fun decode(uri: Uri): Bitmap =
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it)!! }

    private fun near(expected: Int, actual: Int, label: String) {
        val tol = 40
        assertTrue(
            "$label expected ${Integer.toHexString(expected)} got ${Integer.toHexString(actual)}",
            abs(Color.red(expected) - Color.red(actual)) <= tol &&
                abs(Color.green(expected) - Color.green(actual)) <= tol &&
                abs(Color.blue(expected) - Color.blue(actual)) <= tol
        )
    }

    private fun assertQuadrants(bmp: Bitmap, tl: Int, tr: Int, bl: Int, br: Int) {
        val w = bmp.width
        val h = bmp.height
        near(tl, bmp.getPixel(w / 4, h / 4), "top-left")
        near(tr, bmp.getPixel(3 * w / 4, h / 4), "top-right")
        near(bl, bmp.getPixel(w / 4, 3 * h / 4), "bottom-left")
        near(br, bmp.getPixel(3 * w / 4, 3 * h / 4), "bottom-right")
    }

    private fun check(orientation: Int, w: Int, h: Int, tl: Int, tr: Int, bl: Int, br: Int) {
        val file = jpegFile("orient_$orientation.jpg", quadrants(), orientation)
        val result = runBlocking { normalize(Uri.fromFile(file)) }
        if (orientation == 1) {
            assertEquals(Uri.fromFile(file), result)
        } else {
            assertNotEquals(Uri.fromFile(file), result)
        }
        val bmp = decode(result)
        assertEquals("width for $orientation", w, bmp.width)
        assertEquals("height for $orientation", h, bmp.height)
        assertQuadrants(bmp, tl, tr, bl, br)
    }

    @Test fun `orientation 1 is upright`() = check(1, 40, 20, red, green, blue, yellow)
    @Test fun `orientation 2 flips horizontally`() = check(2, 40, 20, green, red, yellow, blue)
    @Test fun `orientation 3 rotates 180`() = check(3, 40, 20, yellow, blue, green, red)
    @Test fun `orientation 4 flips vertically`() = check(4, 40, 20, blue, yellow, red, green)
    @Test fun `orientation 5 transposes`() = check(5, 20, 40, red, blue, green, yellow)
    @Test fun `orientation 6 rotates 90 clockwise`() = check(6, 20, 40, blue, red, yellow, green)
    @Test fun `orientation 7 transverses`() = check(7, 20, 40, yellow, green, blue, red)
    @Test fun `orientation 8 rotates 270`() = check(8, 20, 40, green, yellow, red, blue)

    @Test
    fun `orientation 1 and a small file returns the same Uri`() {
        val file = jpegFile("small_plain.jpg", quadrants(), null)
        val uri = Uri.fromFile(file)
        assertEquals(uri, runBlocking { normalize(uri) })
    }

    @Test
    fun `a 5000x2500 image is returned with longest side 3600 and EXIF orientation absent or 1`() {
        val big = quadrants(5000, 2500)
        val file = jpegFile("big.jpg", big, 6)
        big.recycle()
        val result = runBlocking { normalize(Uri.fromFile(file)) }
        val bmp = decode(result)
        assertEquals(3600, maxOf(bmp.width, bmp.height))
        // rotated 90: portrait, 2:1 ratio kept
        assertEquals(1800, bmp.width)
        val exif = context.contentResolver.openInputStream(result)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        }
        assertTrue(exif == 0 || exif == 1)
        assertQuadrants(bmp, blue, red, yellow, green)
    }

    @Test
    fun `a PNG with no EXIF is returned unchanged`() {
        val file = File(context.cacheDir, "plain.png")
        val bmp = quadrants()
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = Uri.fromFile(file)
        assertEquals(uri, runBlocking { normalize(uri) })
    }

    @Test
    fun `a Uri that cannot be opened returns the same Uri and does not throw`() {
        val uri = Uri.fromFile(File(context.cacheDir, "does_not_exist.jpg"))
        assertEquals(uri, runBlocking { normalize(uri) })
    }

    @Test
    fun `the normalised file lives under cacheDir scan_imports`() {
        val file = jpegFile("where.jpg", quadrants(), 6)
        val result = runBlocking { normalize(Uri.fromFile(file)) }
        assertNotNull(result)
        assertTrue(result.toString().contains("scan_imports"))
        val dir = File(context.cacheDir, "scan_imports")
        assertTrue(dir.listFiles().orEmpty().any { it.name.endsWith(".jpg") })
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `uprightFromExif maps all eight values`() {
        for (o in 1..8) {
            val src = quadrants()
            val out = PdfEngine.uprightFromExif(src, o)
            assertEquals(if (o >= 5) 20 else 40, out.width)
        }
    }

    @Test
    fun `sweepStaleFiles deletes only old files including tmp`() {
        val dir = File(context.cacheDir, "sweep_case").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val old = File(dir, "old.jpg").apply { writeText("x"); setLastModified(now - 25L * 3600 * 1000) }
        val oldTmp = File(dir, "old.tmp").apply { writeText("x"); setLastModified(now - 48L * 3600 * 1000) }
        val fresh = File(dir, "fresh.jpg").apply { writeText("x"); setLastModified(now - 3600 * 1000) }
        assertEquals(2, PdfEngine.sweepStaleFiles(dir, 24L * 3600 * 1000, now))
        assertTrue(!old.exists() && !oldTmp.exists() && fresh.exists())
    }

    @Test
    fun `normalizeImportedImage sweeps scan_imports and camera_scans`() {
        PdfEngine.resetImportSweepForTest()
        val aged = System.currentTimeMillis() - 30L * 3600 * 1000
        val a = File(context.cacheDir, "scan_imports").apply { mkdirs() }.let { File(it, "a.jpg") }
        val b = File(context.cacheDir, "camera_scans").apply { mkdirs() }.let { File(it, "b.jpg") }
        a.writeText("x"); a.setLastModified(aged)
        b.writeText("x"); b.setLastModified(aged)
        val file = jpegFile("sweep_trigger.jpg", quadrants(), 1)
        runBlocking { normalize(Uri.fromFile(file)) }
        assertTrue(!a.exists())
        assertTrue(!b.exists())
    }

    @Test
    fun `transparent sources are flattened onto white`() {
        val bmp = Bitmap.createBitmap(4000, 100, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val file = File(context.cacheDir, "transparent.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val out = decode(runBlocking { normalize(Uri.fromFile(file)) })
        near(Color.WHITE, out.getPixel(out.width / 2, out.height / 2), "centre")
    }

    @Test
    fun `no tmp file is left behind`() {
        val file = jpegFile("clean_tmp.jpg", quadrants(), 6)
        runBlocking { normalize(Uri.fromFile(file)) }
        val dir = File(context.cacheDir, "scan_imports")
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `file_paths xml has a cache-path covering scan_imports`() {
        val parser = context.resources.getXml(com.example.R.xml.file_paths)
        var found = false
        while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "cache-path") {
                val path = parser.getAttributeValue(null, "path").orEmpty()
                if (path == "scan_imports/" || path == "scan_imports" || path == "." || path == "") found = true
            }
            parser.next()
        }
        assertTrue("cache-path for scan_imports/ missing in file_paths.xml", found)
    }
}

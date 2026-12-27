package com.example.ui

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.screens.ScanThumbnail
import com.example.ui.screens.cachedThumbnail
import com.example.ui.screens.loadThumbnail
import com.example.ui.screens.previewKey
import com.example.ui.screens.previewRenderLock
import com.example.ui.screens.resetPreviewQueueForTests
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanThumbnailTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun freshQueues() = resetPreviewQueueForTests()

    /** 900 x 1200, the left half red and the right half blue. */
    private fun item(id: String = "a"): ScannedPageItem {
        val file = File(context.cacheDir, "thumb_$id.png")
        val bmp = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        Canvas(bmp).drawRect(0f, 0f, 450f, 1200f, Paint().apply { color = Color.RED })
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ScannedPageItem(id, Uri.fromFile(file), filterMode = ScanFilterMode.ORIGINAL)
    }

    private fun load(item: ScannedPageItem) =
        runBlocking { withTimeout(20_000) { loadThumbnail(context, item) } }

    @Test
    fun isSmall_croppedAndRotated() {
        val whole = load(item())!!
        assertTrue(whole.height in 200..320)
        assertEquals(0.75f, whole.width / whole.height.toFloat(), 0.01f)

        val rightPart = CropQuad(CropPoint(0.6f, 0f), CropPoint(1f, 0f), CropPoint(1f, 1f), CropPoint(0.6f, 1f))
        val cropped = load(item().copy(crop = rightPart, rotationDegrees = 90))!!.asAndroidBitmap()
        assertTrue("turned", cropped.width > cropped.height)
        assertTrue(cropped.width <= 320)
        assertEquals("only the blue part", Color.BLUE, cropped.getPixel(cropped.width / 2, cropped.height / 2))
        assertEquals(Color.BLUE, cropped.getPixel(cropped.width / 2, cropped.height - 3))
    }

    @Test
    fun isKept_underWhatChangesThePicture() {
        val a = item()
        val first = load(a)
        assertSame(first, load(a.copy(id = "elsewhere", cropNeedsReview = true)))
        assertSame(first, cachedThumbnail(a.previewKey()))
        assertNull(cachedThumbnail(a.copy(rotationDegrees = 90).previewKey()))
    }

    @Test
    fun theCacheIsBounded() {
        val a = item()
        // About 300 KB each, so 60 are more than 12 MB.
        val items = List(60) { a.copy(filterIntensityPercent = it) }
        items.forEach { load(it) }
        val kept = items.mapNotNull { cachedThumbnail(it.previewKey()) }
        assertTrue(kept.size in 20..59)
        assertTrue(kept.sumOf { it.asAndroidBitmap().byteCount } <= 12 * 1024 * 1024)
        assertNull("the oldest goes first", cachedThumbnail(items[0].previewKey()))
    }

    @Test
    fun anUnreadableImage_givesNothing() {
        assertNull(load(ScannedPageItem("x", Uri.fromFile(File(context.cacheDir, "thumb_missing.png")))))
    }

    @Test
    fun doesNotWaitForTheEditorPreview() = runBlocking {
        val lock = previewRenderLock
        lock.lock()
        try {
            val loaded = withTimeout(20_000) { listOf(item("a"), item("b")).map { async { loadThumbnail(context, it) } }.awaitAll() }
            assertTrue(loaded.all { it != null })
        } finally {
            lock.unlock()
        }
    }

    @Test
    fun theSamePictureWantedTwice_isRenderedOnce() = runBlocking {
        val a = item()
        val both = withTimeout(20_000) { List(2) { async { loadThumbnail(context, a) } }.awaitAll() }
        assertTrue(both[0] != null)
        assertSame(both[0], both[1])
    }

    @Test
    @Suppress("DEPRECATION")
    fun lowMemory_emptiesTheCache_beingHiddenDoesNot() {
        val app = context.applicationContext as Application
        val a = item()
        for (level in listOf(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            load(a)
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            assertTrue(cachedThumbnail(a.previewKey()) != null)
            app.onTrimMemory(level)
            assertNull(cachedThumbnail(a.previewKey()))
        }
        load(a)
        app.onLowMemory()
        assertNull(cachedThumbnail(a.previewKey()))
    }

    @Test
    fun shows_andNeverShowsAnotherPage() {
        val shown = mutableStateOf(item("a"))
        compose.setContent { ScanThumbnail(shown.value, "page", Modifier.size(100.dp)) }
        fun ready() = compose.onAllNodesWithTag("scan_thumb_image", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(10_000) { ready() }
        // A page that cannot be read: the picture of the page before must be gone.
        compose.runOnUiThread { shown.value = ScannedPageItem("x", Uri.fromFile(File(context.cacheDir, "thumb_missing.png"))) }
        compose.waitForIdle()
        assertTrue(!ready())
        compose.runOnUiThread { shown.value = item("b") }
        compose.waitUntil(10_000) { ready() }
    }
}

package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.CropQuad
import com.example.ui.screens.ImportCrop
import com.example.ui.screens.suggestImportCrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** The crop suggested for one photo of an imported batch. Synthetic images only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportCropTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun jpeg(name: String, desk: Int, sheet: Int? = null): Uri {
        val bmp = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(desk, desk, desk)) }
        if (sheet != null) Canvas(bmp).apply {
            rotate(6f, 450f, 600f)
            drawRect(150f, 200f, 750f, 1000f, Paint().apply { color = Color.rgb(sheet, sheet, sheet) })
        }
        val file = File(context.cacheDir, "$name.jpg")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return Uri.fromFile(file)
    }

    private fun suggest(uri: Uri) = runBlocking { suggestImportCrop(context, uri) }

    private val unsure = ImportCrop(null, needsReview = true)

    @Test
    fun aBrightRotatedSheetOnADarkDesk_isCropped() {
        val result = suggest(jpeg("sheet", desk = 40, sheet = 235))
        assertFalse(result.needsReview)
        val quad = result.quad
        assertNotNull(quad)
        assertTrue(quad!!.isUsable())
        assertTrue(quad != CropQuad.full())
        // Rotated by 6 degrees: the top edge falls to the right.
        assertTrue(quad.topRight.y > quad.topLeft.y)
    }

    @Test
    fun aUniformImage_isMarked() = assertEquals(unsure, suggest(jpeg("uniform", desk = 180)))

    @Test
    fun aDarkPhoto_isMarked() = assertEquals(unsure, suggest(jpeg("dark", desk = 8, sheet = 20)))

    @Test
    fun anUnreadableUri_isMarked() {
        assertEquals(unsure, suggest(Uri.fromFile(File(context.cacheDir, "missing.jpg"))))
    }

    @Test
    fun aFailingDecode_isMarked() {
        assertEquals(unsure, runBlocking { suggestImportCrop(context, Uri.EMPTY) { _, _ -> throw OutOfMemoryError() } })
    }

    @Test
    fun cancellation_isRethrown() {
        try {
            runBlocking { suggestImportCrop(context, Uri.EMPTY) { _, _ -> throw CancellationException("stop") } }
            fail("expected a CancellationException")
        } catch (_: CancellationException) {
        }
    }
}

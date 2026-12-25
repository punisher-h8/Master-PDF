package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.view.View.MeasureSpec
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import com.example.pdf.suggestQuad
import com.example.ui.i18n.ArabicStrings
import com.example.ui.screens.CropPageDialog
import com.example.ui.theme.MasterPdfTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream

/** Shown in Arabic (right to left) on purpose: the corners are geometric and must not mirror. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CropPageDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applied = mutableListOf<CropQuad?>()
    private var dismissed = 0
    private val square = CropQuad(
        CropPoint(0.2f, 0.2f), CropPoint(0.8f, 0.2f), CropPoint(0.8f, 0.8f), CropPoint(0.2f, 0.8f)
    )

    /** A bright page, off centre, on a dark table. */
    private fun photo(): Bitmap {
        val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(50, 50, 50))
        canvas.drawRect(30f, 60f, 240f, 360f, Paint().apply { color = Color.rgb(230, 230, 230) })
        return bmp
    }

    private fun show(crop: CropQuad?, photo: Bitmap = photo()) {
        val file = File(context.cacheDir, "crop_dialog.png")
        FileOutputStream(file).use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        open(file, crop)
        waitForTag("crop_handle_tl")
    }

    private fun waitForTag(tag: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun open(file: File, crop: CropQuad?) {
        val item = ScannedPageItem("p", Uri.fromFile(file), crop = crop)
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.AR)) {
                CropPageDialog(item, onApply = { applied += it }, onDismiss = { dismissed++ })
            }
        }
    }

    private fun image(): Rect = compose.onNodeWithTag("crop_image").fetchSemanticsNode().boundsInRoot
    private fun centre(tag: String): Offset =
        compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center

    private fun drag(tag: String, first: Offset, second: Offset = Offset.Zero) {
        compose.onNodeWithTag(tag).performTouchInput {
            down(center)
            moveBy(first)
            moveBy(second)
            up()
        }
        compose.waitForIdle()
    }

    private fun apply(): CropQuad? {
        compose.onNodeWithTag("crop_apply").assertIsEnabled().performClick()
        return applied.last()
    }

    private fun assertPoint(x: Float, y: Float, actual: CropPoint) {
        assertEquals(x, actual.x, 0.01f)
        assertEquals(y, actual.y, 0.01f)
    }

    @Test
    fun fourHandles_sitOnTheirCorners_andAreFingerSized() {
        show(square)
        val r = image()
        assertEquals("not distorted", 300f / 400f, r.width / r.height, 0.01f)
        for ((tag, p) in listOf(
            "crop_handle_tl" to square.topLeft, "crop_handle_tr" to square.topRight,
            "crop_handle_br" to square.bottomRight, "crop_handle_bl" to square.bottomLeft
        )) {
            compose.onNodeWithTag(tag).assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            assertEquals(tag, r.left + p.x * r.width, centre(tag).x, 1.5f)
            assertEquals(tag, r.top + p.y * r.height, centre(tag).y, 1.5f)
        }
        compose.onNodeWithText(ArabicStrings.scanCropHint()).assertIsDisplayed()
        for (tag in listOf("crop_auto", "crop_reset", "crop_apply")) compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    @Test
    fun applyingUntouched_returnsTheInitialQuad() {
        show(square)
        assertEquals(square, apply())
    }

    @Test
    fun withoutACrop_itOpensWithTheSuggestion() {
        show(null)
        val suggestion = PdfEngine.suggestQuad(photo())
        assertTrue(suggestion != CropQuad.full())
        assertEquals(suggestion, apply())
    }

    @Test
    fun dragging_movesTheCornerInImageCoordinates() {
        show(square)
        val r = image()
        drag("crop_handle_tl", Offset(20f, 0f), Offset(10f, 15f))
        val q = apply()!!
        assertPoint(0.2f + 30f / r.width, 0.2f + 15f / r.height, q.topLeft)
        assertEquals(square.copy(topLeft = q.topLeft), q)
    }

    @Test
    fun dragging_stopsAtTheImageEdge_andComesBackWithTheFinger() {
        show(square)
        val r = image()
        val out = Offset(-r.width * 0.5f, -r.height * 0.5f)
        drag("crop_handle_tl", out)
        assertPoint(0f, 0f, apply()!!.topLeft)
        drag("crop_handle_tl", out, -out) // the finger returns to where it started
        assertPoint(0f, 0f, apply()!!.topLeft)
        drag("crop_handle_br", -out, out)
        assertPoint(0.8f, 0.8f, apply()!!.bottomRight)
    }

    @Test
    fun crossedCorners_disableApply() {
        show(square)
        val r = image()
        drag("crop_handle_tl", Offset(r.width * 0.5f, 0f))
        drag("crop_handle_tr", Offset(-r.width * 0.5f, 0f))
        compose.onNodeWithTag("crop_apply").assertIsNotEnabled()
        compose.onNodeWithTag("crop_reset").performClick()
        compose.onNodeWithTag("crop_apply").assertIsEnabled()
    }

    @Test
    fun reset_meansNoCrop_andAutoSuggestsAgain() {
        show(square)
        compose.onNodeWithTag("crop_reset").performClick()
        assertEquals(null, apply())
        compose.onNodeWithTag("crop_auto").performClick()
        assertEquals(PdfEngine.suggestQuad(photo()), apply())
    }

    @Test
    fun anUnsureSuggestion_isTheWholePage_withReachableHandles_andAppliesNoCrop() {
        show(null, Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) })
        for (tag in listOf("crop_handle_tl", "crop_handle_tr", "crop_handle_br", "crop_handle_bl")) {
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            // boundsInRoot is what is left after clipping.
            assertEquals("$tag is not cut off", node.size.width.toFloat(), node.boundsInRoot.width, 0.5f)
            assertEquals("$tag is not cut off", node.size.height.toFloat(), node.boundsInRoot.height, 0.5f)
        }
        assertEquals(null, apply())
    }

    @Test
    fun handles_haveSpokenNames() {
        show(square)
        for ((tag, name) in listOf(
            "crop_handle_tl" to ArabicStrings.scanCropTopLeft(), "crop_handle_tr" to ArabicStrings.scanCropTopRight(),
            "crop_handle_br" to ArabicStrings.scanCropBottomRight(), "crop_handle_bl" to ArabicStrings.scanCropBottomLeft()
        )) compose.onNodeWithTag(tag).assertContentDescriptionEquals(name)
    }

    @Test
    fun anUnreadableImage_saysSo_andCanBeCancelled() {
        open(File(context.cacheDir, "crop_missing.png"), null)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(ArabicStrings.scanCropUnreadable()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("crop_apply").assertIsNotEnabled()
        compose.onNodeWithTag("crop_cancel").performClick()
        assertEquals(1, dismissed)
    }

    /**
     * As on a phone: the system makes the dialog's window smaller than the screen ([shorterBy],
     * the bars it keeps free) or lets it lie under the bars and reports them ([bars]).
     */
    private fun checkButtonsAreReachable(shorterBy: Int = 0, bars: Insets = Insets.NONE) {
        show(square)
        val decor = ShadowDialog.getLatestDialog().window!!.decorView
        val height = decor.height - shorterBy
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                decor, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), bars).build()
            )
            decor.measure(
                MeasureSpec.makeMeasureSpec(decor.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            )
            decor.layout(0, 0, decor.width, height)
        }
        for (tag in listOf("crop_apply", "crop_cancel", "crop_auto", "crop_reset", "crop_handle_tl", "crop_handle_br")) {
            val node = compose.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
            val top = node.positionInRoot.y
            val bottom = top + node.size.height // not clipped, unlike boundsInRoot
            assertTrue("$tag $top..$bottom in a window of $height", top >= bars.top && bottom <= height - bars.bottom)
            assertTrue(tag, node.positionInRoot.x >= 0f && node.positionInRoot.x + node.size.width <= decor.width)
        }
        val apply = compose.onNodeWithTag("crop_apply").fetchSemanticsNode().positionInRoot
        val auto = compose.onNodeWithTag("crop_auto").fetchSemanticsNode().positionInRoot
        assertTrue("Apply comes first", apply.y < auto.y || (apply.y == auto.y && apply.x > auto.x)) // Arabic
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun buttons_fitAWindowBetweenTheSystemBars() = checkButtonsAreReachable(shorterBy = 80)

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun buttons_stayAboveTheNavigationBar() = checkButtonsAreReachable(bars = Insets.of(0, 32, 0, 48))

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun buttons_fitInLandscape() = checkButtonsAreReachable(shorterBy = 72)

    @Test
    fun cancel_changesNothing() {
        show(square)
        compose.onNodeWithText(ArabicStrings.cancel).performClick()
        assertEquals(1, dismissed)
        assertTrue(applied.isEmpty())
    }
}

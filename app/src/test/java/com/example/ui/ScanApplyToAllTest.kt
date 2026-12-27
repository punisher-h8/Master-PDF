package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.screens.resetPreviewQueueForTests
import com.example.ui.theme.MasterPdfTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** "Apply to all pages" and the "check the crop" mark, on both scanner screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp", shadows = [ShadowNoDocumentScanner::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanApplyToAllTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tester by lazy { StateRestorationTester(compose) }

    @Before
    fun freshPreviewQueue() = resetPreviewQueueForTests()

    /** Uniform grey: no page edges can be found. */
    private fun photos(count: Int): List<Uri> = List(count) { i ->
        val file = File(context.cacheDir, "apply_$i.png")
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Uri.fromFile(file)
    }

    private fun show(count: Int, screen: @Composable () -> Unit) {
        val uris = photos(count)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    if (contract is ActivityResultContracts.PickMultipleVisualMedia) dispatchResult(requestCode, uris)
                }
            }
        }
        tester.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { screen() }
            }
        }
    }

    @Composable
    private fun Scanner() = DocumentScannerScreen(
        isBusy = false, showBackButton = false, onBack = {}, onCompileScan = { _, _, _ -> },
        onSaveImagesToGallery = { _, _, _ -> }, onShareScan = { _, _, _, _, _ -> }
    )

    @Composable
    private fun Camera() = QuickCameraScreen(
        isBusy = false, onCompileCapture = { _, _, _ -> }, onSaveImagesToGallery = { _, _, _ -> },
        onShareScan = { _, _, _, _, _ -> }, onOpenScannerTab = {}
    )

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(10_000) { condition() }

    private fun scrollTo(tag: String) =
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(tag))

    private fun importPhotos(galleryTag: String, total: Int = 2) {
        compose.onNodeWithTag(galleryTag).performClick()
        waitForPage(total, total)
    }

    private fun waitForPage(n: Int, of: Int) = waitFor { shows("${EnglishStrings.onPageLabel} $n / $of") }

    private fun setIntensity(value: Float) {
        scrollTo("scan_intensity_slider")
        compose.onNodeWithTag("scan_intensity_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        compose.waitForIdle()
    }

    // The camera screen's page card is one tall list item: also scroll to the node inside it.
    private fun applyButton(): SemanticsNodeInteraction {
        scrollTo("scan_apply_all")
        return compose.onNodeWithTag("scan_apply_all").performScrollTo()
    }

    private fun openFirstPage(thumbTag: String) {
        scrollTo(thumbTag)
        compose.onNodeWithTag(thumbTag).performClick()
        compose.waitForIdle()
    }

    private fun showsPercent(value: Int): Boolean {
        scrollTo("scan_intensity_slider")
        return shows("$value%")
    }

    private fun checkApplyAndUndo(galleryTag: String, thumb: String) {
        importPhotos(galleryTag)
        applyButton().assertIsNotEnabled()
        setIntensity(40f)
        applyButton().assertIsEnabled().performClick()
        compose.waitForIdle()
        applyButton().assertIsNotEnabled()
        openFirstPage("${thumb}_0")
        assert(showsPercent(40))
        // The undo is still offered after the phone was turned.
        tester.emulateSavedInstanceStateRestore()
        waitFor { shows(EnglishStrings.undoAction) }
        compose.onNodeWithText(EnglishStrings.undoAction).performClick()
        waitFor { showsPercent(100) }
        openFirstPage("${thumb}_1")
        assert(showsPercent(40))
    }

    @Test
    fun scanner_applyToAll_andUndo() {
        show(2) { Scanner() }
        checkApplyAndUndo("scanner_gallery_button", "scanned_thumb")
    }

    @Test
    fun camera_applyToAll_andUndo() {
        show(2) { Camera() }
        checkApplyAndUndo("camera_empty_gallery_button", "camera_thumb")
    }

    private fun undo() {
        waitFor { shows(EnglishStrings.undoAction) }
        compose.onNodeWithText(EnglishStrings.undoAction).performClick()
        compose.waitForIdle()
    }

    private fun checkApplyThenDeleteThenUndo(galleryTag: String, cardTag: String, deleteTag: String, thumb: String) {
        importPhotos(galleryTag, total = 3)
        setIntensity(40f)
        applyButton().performClick()
        openFirstPage("${thumb}_0")
        scrollTo(cardTag)
        compose.onNodeWithTag(deleteTag).performScrollTo().performClick()
        waitFor { shows(EnglishStrings.scanPagesDeleted(1)) }
        compose.onAllNodesWithText(EnglishStrings.undoAction).assertCountEquals(1)
        undo()
        scrollTo(cardTag)
        waitForPage(2, 3)
        for (i in 0..2) {
            openFirstPage("${thumb}_$i")
            assert(showsPercent(40)) { "page ${i + 1} lost the applied look" }
        }
        assert(!shows(EnglishStrings.undoAction))
    }

    @Test
    fun scanner_deleteAfterApply_undoBringsThePageBackWithTheAppliedLook() {
        show(3) { Scanner() }
        checkApplyThenDeleteThenUndo("scanner_gallery_button", "scanner_page_card", "scanner_delete_page_button", "scanned_thumb")
    }

    @Test
    fun camera_deleteAfterApply_undoBringsThePageBackWithTheAppliedLook() {
        show(3) { Camera() }
        checkApplyThenDeleteThenUndo("camera_empty_gallery_button", "camera_page_card", "camera_delete_shot_button", "camera_thumb")
    }

    private fun checkDeleteThenApply(galleryTag: String, cardTag: String, deleteTag: String) {
        importPhotos(galleryTag, total = 3)
        scrollTo(cardTag)
        compose.onNodeWithTag(deleteTag).performScrollTo().performClick()
        waitFor { shows(EnglishStrings.scanPagesDeleted(1)) }
        setIntensity(40f)
        // Not a tap: the delete's snackbar may lie over the button until the list is scrolled on.
        applyButton().performSemanticsAction(SemanticsActions.OnClick)
        waitFor { shows(EnglishStrings.scanAppliedToAll()) }
        assert(!shows(EnglishStrings.scanPagesDeleted(1)))
        compose.onAllNodesWithText(EnglishStrings.undoAction).assertCountEquals(1)
        undo()
        assert(!shows(EnglishStrings.undoAction))
        scrollTo(cardTag)
        waitForPage(2, 2) // the look is undone, the delete is not
    }

    @Test
    fun scanner_applyAfterDelete_offersOnlyTheLookUndo() {
        show(3) { Scanner() }
        checkDeleteThenApply("scanner_gallery_button", "scanner_page_card", "scanner_delete_page_button")
    }

    @Test
    fun camera_applyAfterDelete_offersOnlyTheLookUndo() {
        show(3) { Camera() }
        checkDeleteThenApply("camera_empty_gallery_button", "camera_page_card", "camera_delete_shot_button")
    }

    @Test
    fun scanner_theAppliedLookIsTheDefaultForNewPages_untilUndone() {
        show(2) { Scanner() }
        importPhotos("scanner_gallery_button")
        setIntensity(40f) // page 2, and the default
        openFirstPage("scanned_thumb_0")
        applyButton().performClick() // 100 from page 1
        scrollTo("scanner_gallery_button")
        importPhotos("scanner_gallery_button", total = 4)
        assert(showsPercent(100))
        undo()
        scrollTo("scanner_gallery_button")
        importPhotos("scanner_gallery_button", total = 6)
        assert(showsPercent(40))
    }

    @Test
    fun onePage_hasNoApplyButton() {
        show(1) { Scanner() }
        compose.onNodeWithTag("scanner_gallery_button").performClick()
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
        scrollTo("scan_sharpen_slider")
        assert(count("scan_apply_all") == 0)
        assert(count("scan_crop_badge") == 0)
    }

    private fun checkReviewMark(galleryTag: String, thumb: String) {
        importPhotos(galleryTag)
        scrollTo("scan_crop_review")
        assert(shows(EnglishStrings.scanCropReview()))
        scrollTo("${thumb}_1")
        assert(count("scan_crop_badge") == 2)
        // Applying the dialog, here with the whole page, clears this page's mark only.
        scrollTo("scan_crop_review")
        compose.onNodeWithTag("scan_crop_review_button").performScrollTo().performClick()
        waitFor { count("crop_apply") == 1 }
        waitFor { compose.onAllNodes(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Disabled, Unit).and(hasTestTag("crop_apply"))).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("crop_reset").performClick()
        compose.onNodeWithTag("crop_apply").performClick()
        waitFor { count("crop_apply") == 0 }
        assert(count("scan_crop_review") == 0)
        scrollTo("${thumb}_1")
        assert(count("scan_crop_badge") == 1)
    }

    @Test
    fun scanner_batchWithoutEdges_isMarkedUntilTheCropIsApplied() {
        show(2) { Scanner() }
        checkReviewMark("scanner_gallery_button", "scanned_thumb")
    }

    @Test
    fun camera_batchWithoutEdges_isMarkedUntilTheCropIsApplied() {
        show(2) { Camera() }
        checkReviewMark("camera_empty_gallery_button", "camera_thumb")
    }

    @Test
    fun camera_photoMode_marksNothing() {
        show(2) { Camera() }
        compose.onNodeWithTag("camera_mode_photo").performClick()
        importPhotos("camera_empty_gallery_button")
        scrollTo("camera_thumb_1")
        assert(count("scan_crop_badge") == 0)
        assert(count("scan_crop_review") == 0)
    }
}

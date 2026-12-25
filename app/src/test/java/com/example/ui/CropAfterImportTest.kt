package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.theme.MasterPdfTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** One photo from the gallery opens the crop dialog at once; several do not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CropAfterImportTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun photos(count: Int): List<Uri> = List(count) { i ->
        val file = File(context.cacheDir, "import_$i.png")
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Uri.fromFile(file)
    }

    /** Answers the photo picker at once with [uris]. */
    private fun show(uris: List<Uri>, screen: @Composable () -> Unit) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    if (contract is ActivityResultContracts.PickMultipleVisualMedia) dispatchResult(requestCode, uris)
                }
            }
        }
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.AR)) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { screen() }
            }
        }
    }

    private fun waitFor(tag: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun dialogs() = compose.onAllNodesWithTag("crop_apply").fetchSemanticsNodes().size

    private fun checkOnePhoto(galleryTag: String, cropTag: String) {
        compose.onNodeWithTag(galleryTag).performClick()
        waitFor("crop_handle_tl")
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitUntil(5_000) { dialogs() == 0 }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(cropTag))
        compose.onNodeWithTag(cropTag).assertIsDisplayed().performClick()
        waitFor("crop_handle_tl")
        compose.onNodeWithTag("crop_apply").performClick()
        compose.waitUntil(5_000) { dialogs() == 0 }
    }

    private fun checkSeveralPhotos(galleryTag: String, cropTag: String) {
        compose.onNodeWithTag(galleryTag).performClick()
        waitFor(cropTag)
        compose.waitForIdle()
        assert(dialogs() == 0)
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

    @Test
    fun scanner_onePhoto() {
        show(photos(1)) { Scanner() }
        checkOnePhoto("scanner_gallery_button", "scanner_crop_button")
    }

    @Test
    fun scanner_severalPhotos() {
        show(photos(2)) { Scanner() }
        checkSeveralPhotos("scanner_gallery_button", "scanner_crop_button")
    }

    @Test
    fun camera_onePhoto() {
        show(photos(1)) { Camera() }
        checkOnePhoto("camera_empty_gallery_button", "camera_crop_button")
    }

    @Test
    fun camera_severalPhotos() {
        show(photos(2)) { Camera() }
        checkSeveralPhotos("camera_empty_gallery_button", "camera_crop_button")
    }
}

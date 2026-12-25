package com.example.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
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
import com.google.android.gms.common.Feature
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.io.FileOutputStream

/** One photo from the gallery opens the crop dialog at once; several, or smart-scanner pages, do not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp", shadows = [ShadowDocumentScanning::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CropAfterImportTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    // A preview render orphaned by an earlier test must not hold the process-wide render queue.
    @Before
    fun freshPreviewQueue() = com.example.ui.screens.resetPreviewQueueForTests()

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
                    if (contract is ActivityResultContracts.StartIntentSenderForResult) {
                        val scan = GmsDocumentScanningResult.zza(uris, uris.map { "" }, null, uris.size)
                        val data = Intent().putExtra("extra_scanning_result", scan)
                        dispatchResult(requestCode, Activity.RESULT_OK, data)
                    }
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

    private fun checkNoDialog(sourceTag: String, cropTag: String) {
        compose.onNodeWithTag(sourceTag).performClick()
        waitFor(cropTag)
        compose.waitForIdle()
        assertEquals(0, dialogs())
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
        checkNoDialog("scanner_gallery_button", "scanner_crop_button")
    }

    @Test
    fun camera_onePhoto() {
        show(photos(1)) { Camera() }
        checkOnePhoto("camera_empty_gallery_button", "camera_crop_button")
    }

    @Test
    fun camera_severalPhotos() {
        show(photos(2)) { Camera() }
        checkNoDialog("camera_empty_gallery_button", "camera_crop_button")
    }

    @Test
    fun scanner_smartScannerPage() {
        show(photos(1)) { Scanner() }
        checkNoDialog("scanner_camera_button", "scanner_crop_button")
    }
}

/** Stands in for the Play Services scanner: hands out an intent, the fake registry the result. */
@Implements(GmsDocumentScanning::class)
class ShadowDocumentScanning {
    companion object {
        @JvmStatic
        @Implementation
        fun getClient(options: GmsDocumentScannerOptions): GmsDocumentScanner = object : GmsDocumentScanner {
            override fun getStartScanIntent(activity: Activity): Task<IntentSender> = Tasks.forResult(
                PendingIntent.getActivity(activity, 0, Intent("scan"), PendingIntent.FLAG_IMMUTABLE).intentSender
            )

            override fun getOptionalFeatures(): Array<Feature> = emptyArray()
        }
    }
}

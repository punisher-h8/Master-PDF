package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.theme.MasterPdfTheme
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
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

/** On a 360 dp phone every page toolbar button lies inside the page card (none is clipped). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp", shadows = [ShadowDocumentScanning::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanToolbarLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun freshPreviewQueue() = com.example.ui.screens.resetPreviewQueueForTests()

    private fun photos(count: Int): List<Uri> = List(count) { i ->
        val file = File(context.cacheDir, "toolbar_$i.png")
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Uri.fromFile(file)
    }

    private fun show(uris: List<Uri>, screen: @Composable () -> Unit) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    if (contract is ActivityResultContracts.StartIntentSenderForResult) {
                        val scan = GmsDocumentScanningResult.zza(uris, uris.map { "" }, null, uris.size)
                        dispatchResult(requestCode, Activity.RESULT_OK, Intent().putExtra("extra_scanning_result", scan))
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

    private fun assertInsideCard(cardTag: String, buttonTags: List<String>) {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(buttonTags.first()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(cardTag))
        val card = compose.onNodeWithTag(cardTag).getUnclippedBoundsInRoot()
        for (tag in buttonTags) {
            val b = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag left ${b.left} < card ${card.left}", b.left >= card.left - 0.5.dp)
            assertTrue("$tag right ${b.right} > card ${card.right}", b.right <= card.right + 0.5.dp)
        }
    }

    @Test
    fun scanner_toolbarFitsAt360dp() {
        show(photos(2)) {
            DocumentScannerScreen(
                isBusy = false, showBackButton = false, onBack = {}, onCompileScan = { _, _, _ -> },
                onSaveImagesToGallery = { _, _, _ -> }, onShareScan = { _, _, _, _, _ -> }
            )
        }
        compose.onNodeWithTag("scanner_gallery_button").performClick()
        assertInsideCard(
            "scanner_page_card",
            listOf(
                "scanner_rotate_button", "scanner_crop_button", "scanner_compare_button",
                "scanner_move_up_button", "scanner_move_down_button", "scanner_delete_page_button", "scanner_retake_button"
            )
        )
    }

    @Test
    fun camera_toolbarFitsAt360dp() {
        show(photos(2)) {
            QuickCameraScreen(
                isBusy = false, onCompileCapture = { _, _, _ -> }, onSaveImagesToGallery = { _, _, _ -> },
                onShareScan = { _, _, _, _, _ -> }, onOpenScannerTab = {}
            )
        }
        compose.onNodeWithTag("camera_empty_gallery_button").performClick()
        assertInsideCard(
            "camera_page_card",
            listOf("camera_rotate_button", "camera_crop_button", "camera_compare_button", "camera_delete_shot_button", "camera_retake_button")
        )
    }
}

package com.example.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.data.ScannedPageItem
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.screens.readImportBatch
import com.example.ui.screens.rememberPhotoImporter
import com.example.ui.screens.resetPreviewQueueForTests
import com.example.ui.theme.MasterPdfTheme
import com.google.android.gms.common.Feature
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** "Retake" replaces the photo of the open page, on both scanner screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp", shadows = [ShadowRetakeScanner::class, ShadowFileProvider::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanRetakeTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val tester by lazy { StateRestorationTester(compose) }

    /** What the finish sheet's "save" got last. */
    private var saved: List<ScannedPageItem> = emptyList()

    @Before
    fun fresh() {
        resetPreviewQueueForTests()
        ShadowRetakeScanner.available = false
        ShadowRetakeScanner.asked.clear()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
    }

    private fun photo(file: File): Uri {
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    /** The gallery gives two photos at once; camera and scanner wait to be answered. */
    private inner class Registry : ActivityResultRegistry() {
        var cameraRequest = -1
        var scanRequest = -1
        var cameraLaunches = 0
        var failingLaunches = false
        private lateinit var cameraUri: Uri

        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
        ) {
            if (contract is ActivityResultContracts.PickMultipleVisualMedia) {
                dispatchResult(requestCode, List(2) { photo(File(app.cacheDir, "retake_$it.png")) })
            }
            if (failingLaunches && (contract is ActivityResultContracts.TakePicture ||
                    contract is ActivityResultContracts.RequestPermission)
            ) throw ActivityNotFoundException("no camera")
            if (contract is ActivityResultContracts.TakePicture) {
                cameraLaunches++
                cameraRequest = requestCode
                cameraUri = input as Uri
            }
            if (contract is ActivityResultContracts.StartIntentSenderForResult) scanRequest = requestCode
        }

        fun answerCamera(taken: Boolean, readable: Boolean = true) {
            if (taken && readable) photo(File(cameraUri.path!!))
            if (taken && !readable) File(cameraUri.path!!).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(0))
            val request = cameraRequest
            cameraRequest = -1
            compose.runOnUiThread { dispatchResult(request, taken) }
            compose.waitForIdle()
        }

        fun answerScan(uri: Uri?) {
            val request = scanRequest
            scanRequest = -1
            compose.runOnUiThread {
                if (uri == null) dispatchResult(request, Activity.RESULT_CANCELED, Intent())
                else {
                    val scan = GmsDocumentScanningResult.zza(listOf(uri), listOf(""), null, 1)
                    dispatchResult(request, Activity.RESULT_OK, Intent().putExtra("extra_scanning_result", scan))
                }
            }
            compose.waitForIdle()
        }
    }

    private val registry = Registry()

    private val lifecycle = object : LifecycleOwner {
        val events = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = events
    }

    private fun send(event: Lifecycle.Event) {
        compose.runOnUiThread { lifecycle.events.handleLifecycleEvent(event) }
        compose.waitForIdle()
    }

    private class Screen(
        val prefix: String, val gallery: String, val add: String, val card: String,
        val thumb: String, val finish: String, val content: @Composable () -> Unit
    )

    private val scanner = Screen(
        "scanner", "scanner_gallery_button", "scanner_camera_button", "scanner_page_card",
        "scanned_thumb", "scanner_compile_button"
    ) {
        DocumentScannerScreen(
            isBusy = false, showBackButton = false, onBack = {}, onCompileScan = { _, p, _ -> saved = p },
            onSaveImagesToGallery = { _, _, _ -> }, onShareScan = { _, _, _, _, _ -> }
        )
    }

    private val camera = Screen(
        "camera", "camera_empty_gallery_button", "camera_capture_next_button", "camera_page_card",
        "camera_thumb", "camera_save_pdf_button"
    ) {
        QuickCameraScreen(
            isBusy = false, onCompileCapture = { _, p, _ -> saved = p }, onSaveImagesToGallery = { _, _, _ -> },
            onShareScan = { _, _, _, _, _ -> }, onOpenScannerTab = {}
        )
    }

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle() // the scanner's task reports through the looper
        condition()
    }

    private fun scrollTo(tag: String) =
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(tag))

    private fun click(tag: String) {
        scrollTo(tag)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun savedPages(screen: Screen): List<ScannedPageItem> {
        saved = emptyList()
        click(screen.finish)
        compose.onNodeWithTag("scan_finish_save_library").performScrollTo().performClick()
        compose.waitForIdle()
        return saved
    }

    /** Two pages; the first is open, turned once and with intensity 40. */
    private fun twoPages(screen: Screen): List<ScannedPageItem> {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.runOnUiThread { lifecycle.events.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
        tester.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides owner,
                    LocalLifecycleOwner provides lifecycle
                ) { screen.content() }
            }
        }
        compose.onNodeWithTag(screen.gallery).performClick()
        waitFor { shows("${EnglishStrings.onPageLabel} 2 / 2") }
        scrollTo("${screen.thumb}_0")
        compose.onNodeWithTag("${screen.thumb}_0").performClick()
        compose.waitForIdle()
        click("${screen.prefix}_rotate_button")
        scrollTo("scan_intensity_slider")
        compose.onNodeWithTag("scan_intensity_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        compose.waitForIdle()
        return savedPages(screen)
    }

    private fun retake(screen: Screen) {
        click("${screen.prefix}_retake_button")
        waitFor { registry.cameraRequest != -1 || registry.scanRequest != -1 }
    }

    private fun add(screen: Screen) {
        click(screen.add)
        waitFor { registry.cameraRequest != -1 || registry.scanRequest != -1 }
    }

    private fun assertReplaced(before: ScannedPageItem, after: ScannedPageItem) {
        assertNotEquals(before.uri, after.uri)
        assertEquals(
            before.copy(uri = after.uri, rotationDegrees = 0, crop = null, cropNeedsReview = false),
            after
        )
    }

    // ---- the plain camera ----

    private fun checkCameraRetake(screen: Screen) {
        val before = twoPages(screen)
        assertEquals(90, before[0].rotationDegrees)
        retake(screen)
        tester.emulateSavedInstanceStateRestore() // the camera app is open and the phone is turned
        registry.answerCamera(true)
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
        val after = savedPages(screen)
        assertEquals(2, after.size)
        assertReplaced(before[0], after[0])
        assertEquals(before[1], after[1])
    }

    @Test
    fun scanner_cameraRetake_replacesThePage() = checkCameraRetake(scanner)

    @Test
    fun camera_cameraRetake_replacesThePage() = checkCameraRetake(camera)

    private fun checkCancelThenAdd(screen: Screen) {
        val before = twoPages(screen)
        retake(screen)
        registry.answerCamera(false)
        assertEquals(before, savedPages(screen))
        add(screen)
        registry.answerCamera(true)
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
        val after = savedPages(screen)
        assertEquals(3, after.size)
        assertEquals(before, after.take(2))
    }

    @Test
    fun scanner_cancelledCameraRetake_changesNothing_andTheNextCaptureAdds() = checkCancelThenAdd(scanner)

    @Test
    fun camera_cancelledCameraRetake_changesNothing_andTheNextCaptureAdds() = checkCancelThenAdd(camera)

    private fun checkDeletedMeanwhile(screen: Screen, delete: String) {
        val before = twoPages(screen)
        retake(screen)
        click(delete)
        registry.answerCamera(true)
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
        assert(shows("${EnglishStrings.onPageLabel} 2 / 2")) { "the new page is the open one" }
        val after = savedPages(screen)
        assertEquals(2, after.size)
        assertEquals(before[1], after[0])
        assert(after[1].id !in before.map { it.id })
    }

    @Test
    fun scanner_pageDeletedDuringARetake_thePhotoIsAddedAtTheEnd() =
        checkDeletedMeanwhile(scanner, "scanner_delete_page_button")

    @Test
    fun camera_pageDeletedDuringARetake_thePhotoIsAddedAtTheEnd() =
        checkDeletedMeanwhile(camera, "camera_delete_shot_button")

    // ---- the document scanner ----

    private fun checkScannerRetake(screen: Screen) {
        val before = twoPages(screen)
        ShadowRetakeScanner.available = true
        retake(screen)
        assertEquals(createDocumentScannerOptions(1), ShadowRetakeScanner.asked.last())
        tester.emulateSavedInstanceStateRestore()
        registry.answerScan(photo(File(app.cacheDir, "scanned.png")))
        assertEquals(0, count("crop_cancel"))
        val after = savedPages(screen)
        assertEquals(2, after.size)
        assertReplaced(before[0], after[0])
        assertEquals(before[1], after[1])
    }

    @Test
    fun scanner_documentScannerRetake_replacesThePage_withoutCropDialog() = checkScannerRetake(scanner)

    @Test
    fun camera_documentScannerRetake_replacesThePage_withoutCropDialog() = checkScannerRetake(camera)

    private fun checkScannerCancelThenAdd(screen: Screen) {
        val before = twoPages(screen)
        ShadowRetakeScanner.available = true
        retake(screen)
        registry.answerScan(null)
        assertEquals(before, savedPages(screen))
        add(screen)
        assertEquals(createDocumentScannerOptions(30), ShadowRetakeScanner.asked.last())
        registry.answerScan(photo(File(app.cacheDir, "scanned.png")))
        val after = savedPages(screen)
        assertEquals(3, after.size)
        assertEquals(before, after.take(2))
    }

    @Test
    fun scanner_cancelledScanRetake_changesNothing_andTheNextScanAdds() = checkScannerCancelThenAdd(scanner)

    @Test
    fun camera_cancelledScanRetake_changesNothing_andTheNextScanAdds() = checkScannerCancelThenAdd(camera)

    // ---- edge cases ----

    private fun cancelCrop() {
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
    }

    private fun checkQuickSecondTap(screen: Screen) {
        val before = twoPages(screen)
        retake(screen)
        val asked = ShadowRetakeScanner.asked.size
        click(screen.add) // before the camera covers the screen
        click("${screen.prefix}_retake_button")
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertEquals("no second scan", asked, ShadowRetakeScanner.asked.size)
        assertEquals("one camera", 1, registry.cameraLaunches)
        registry.answerCamera(true)
        cancelCrop()
        val after = savedPages(screen)
        assertEquals(2, after.size)
        assertReplaced(before[0], after[0])
    }

    @Test
    fun scanner_tapsWhileTheCameraIsOpening_areIgnored() = checkQuickSecondTap(scanner)

    @Test
    fun camera_tapsWhileTheCameraIsOpening_areIgnored() = checkQuickSecondTap(camera)

    private fun checkNextCaptureWorks() {
        add(scanner)
        registry.answerCamera(true)
        cancelCrop()
        assertEquals(3, savedPages(scanner).size)
    }

    @Test
    fun aCameraThatCannotBeLaunched_saysSo_andLeavesNothingPending() {
        val before = twoPages(scanner)
        registry.failingLaunches = true
        click("scanner_retake_button")
        waitFor { shows(EnglishStrings.scanCaptureFailed()) }
        assertEquals(before, savedPages(scanner))
        registry.failingLaunches = false
        checkNextCaptureWorks()
    }

    @Test
    fun aPermissionRequestThatCannotBeLaunched_doesNotCrash() {
        val before = twoPages(scanner)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        registry.failingLaunches = true
        click("scanner_retake_button")
        waitFor { shows(EnglishStrings.scanCaptureFailed()) }
        assertEquals(before, savedPages(scanner))
    }

    @Test
    fun recreatedWithoutEverGettingAResult_theButtonsStillWork() {
        twoPages(scanner)
        retake(scanner)
        tester.emulateSavedInstanceStateRestore()
        registry.cameraRequest = -1
        checkNextCaptureWorks()
    }

    @Test
    fun backOnTheScreenWithoutAResult_theButtonsStillWork() {
        twoPages(scanner)
        retake(scanner)
        send(Lifecycle.Event.ON_PAUSE)
        send(Lifecycle.Event.ON_RESUME)
        registry.cameraRequest = -1
        checkNextCaptureWorks()
    }

    private fun checkUnreadablePhoto(screen: Screen) {
        val before = twoPages(screen)
        retake(screen)
        registry.answerCamera(true, readable = false)
        waitFor { shows(EnglishStrings.scanCaptureFailed()) }
        assertEquals(0, count("crop_cancel"))
        assertEquals(before, savedPages(screen))
    }

    @Test
    fun scanner_anUnreadableRetake_keepsTheOldPage() = checkUnreadablePhoto(scanner)

    @Test
    fun camera_anUnreadableRetake_keepsTheOldPage() = checkUnreadablePhoto(camera)

    private fun checkUndoApplyAfterRetake(screen: Screen) {
        twoPages(screen)
        click("scan_apply_all")
        val applied = savedPages(screen)
        assertEquals(40, applied[1].filterIntensityPercent)
        scrollTo("${screen.thumb}_1")
        compose.onNodeWithTag("${screen.thumb}_1").performClick()
        compose.waitForIdle()
        retake(screen)
        registry.answerCamera(true)
        cancelCrop()
        compose.onNodeWithText(EnglishStrings.undoAction).performClick()
        compose.waitForIdle()
        val after = savedPages(screen)
        assertEquals("the old look", 100, after[1].filterIntensityPercent)
        assertNotEquals("the new photo", applied[1].uri, after[1].uri)
        assertEquals(0, after[1].rotationDegrees)
        assertEquals(applied[0], after[0])
    }

    @Test
    fun scanner_undoApplyToAllAfterARetake_keepsTheNewPhoto() = checkUndoApplyAfterRetake(scanner)

    @Test
    fun camera_undoApplyToAllAfterARetake_keepsTheNewPhoto() = checkUndoApplyAfterRetake(camera)

    // ---- the saved batches ----

    private fun read(vararg saved: String) = readImportBatch(saved.toList()).run { Triple(crop, target, photos) }

    @Test
    fun savedBatches_ofOlderLayouts_keepTheirPhotos_andNeverCrash() {
        val uris = listOf("file:///a", "content://b/c")
        assertEquals(Triple(true, "page", uris), read("id", "v2", "true", "page", uris[0], uris[1]))
        assertEquals(Triple(false, null, uris), read("id", "v2", "false", "", uris[0], uris[1]))
        assertEquals(Triple(false, null, uris.take(1)), read("id", uris[0])) // 1.3.0
        assertEquals(Triple(false, null, uris), read("id", uris[0], uris[1]))
        assertEquals(Triple(false, null, uris.take(1)), read("id", "true", uris[0]))
        assertEquals(Triple(false, null, emptyList<String>()), read("id"))
        assertEquals(Triple(false, null, emptyList<String>()), read("id", "v2"))
    }

    // ---- the import of the new photo ----

    @Test
    fun aRecreationDuringTheImportOfARetake_stillReplaces() {
        val retaken = mutableListOf<Pair<String, Uri>>()
        val added = mutableListOf<List<Uri>>()
        var hang = true
        lateinit var replace: (String, Uri) -> Unit
        tester.setContent {
            val importer = rememberPhotoImporter(
                normalize = { _, uri ->
                    if (hang) awaitCancellation()
                    Uri.parse("$uri/upright")
                },
                autoCrop = true,
                readable = { _, _ -> true },
                onRetaken = { id, uri -> retaken += id to uri },
                onImported = { uris, _ -> added += uris }
            )
            replace = importer.replace
        }
        compose.runOnUiThread { replace("page", Uri.parse("file:///a")) }
        compose.waitForIdle()
        hang = false
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf("page" to Uri.parse("file:///a/upright")), retaken)
        assertEquals(emptyList<List<Uri>>(), added)
    }
}

/** The Play Services scanner, there or not as the test says; remembers what it was asked for. */
@Implements(GmsDocumentScanning::class)
class ShadowRetakeScanner {
    companion object {
        var available = false
        val asked = mutableListOf<GmsDocumentScannerOptions>()

        @JvmStatic
        @Implementation
        fun getClient(options: GmsDocumentScannerOptions): GmsDocumentScanner = object : GmsDocumentScanner {
            override fun getStartScanIntent(activity: Activity): Task<IntentSender> {
                asked += options
                return if (available) Tasks.forResult(
                    PendingIntent.getActivity(activity, 0, Intent("scan"), PendingIntent.FLAG_IMMUTABLE).intentSender
                ) else Tasks.forException(IllegalStateException("not available"))
            }

            override fun getOptionalFeatures(): Array<Feature> = emptyArray()
        }
    }
}

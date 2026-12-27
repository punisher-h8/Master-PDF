package com.example.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.ImportCrop
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.ImagesToPdfScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.screens.ScannedPagesSaver
import com.example.ui.screens.rememberPhotoImporter
import com.example.ui.screens.resetPreviewQueueForTests
import com.example.ui.theme.MasterPdfTheme
import com.google.android.gms.common.Feature
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import java.io.File
import java.io.FileOutputStream

/** What the scanner screens keep when the activity is recreated, e.g. by turning the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp", shadows = [ShadowNoDocumentScanner::class, ShadowFileProvider::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanStateRestoreTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val tester by lazy { StateRestorationTester(compose) }

    @Before
    fun freshPreviewQueue() = resetPreviewQueueForTests()

    // ---- the saver ----

    /** Through real saved-state bytes, as after the process was killed. */
    private fun roundTrip(pages: List<ScannedPageItem>): List<ScannedPageItem> {
        val saved = with(ScannedPagesSaver) { SaverScope { true }.save(pages) }!!
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().apply { putSerializable("pages", saved) })
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION", "UNCHECKED_CAST")
            val read = parcel.readBundle(javaClass.classLoader)!!.getSerializable("pages") as ArrayList<ArrayList<Any?>>
            return ScannedPagesSaver.restore(read)!!
        } finally {
            parcel.recycle()
        }
    }

    private val full = ScannedPageItem(
        id = "a", uri = Uri.parse("content://x.fileprovider/scan_imports/%D8%B5.jpg?a=1"), rotationDegrees = 270,
        filterMode = ScanFilterMode.CLEAN_GRAY, filterIntensityPercent = 35, sharpenPercent = 60,
        crop = CropQuad(CropPoint(0.1f, 0.2f), CropPoint(0.9f, 0.15f), CropPoint(0.95f, 0.8f), CropPoint(0.05f, 0.85f))
    )

    @Test
    fun saver_keepsEveryField() {
        assertEquals(listOf(full), roundTrip(listOf(full)))
        assertEquals(listOf(full.copy(crop = null)), roundTrip(listOf(full.copy(crop = null))))
        assertEquals(emptyList<ScannedPageItem>(), roundTrip(emptyList()))
        val many = List(30) { i ->
            full.copy(
                id = "p$i", rotationDegrees = i % 4 * 90, crop = full.crop.takeIf { i % 2 == 0 },
                filterMode = ScanFilterMode.entries[i % ScanFilterMode.entries.size]
            )
        }
        assertEquals(many, roundTrip(many))
    }

    @Test
    fun saver_keepsTheReviewMark() {
        val pages = listOf(full.copy(cropNeedsReview = true), full.copy(id = "b", cropNeedsReview = false))
        assertEquals(pages, roundTrip(pages))
    }

    @Test
    fun saver_restoresAnOlderSevenFieldEntry() {
        val old = arrayListOf<Any?>("a", "file:///a", 90, "CLEAN", 100, 0, null)
        assertEquals(
            listOf(ScannedPageItem("a", Uri.parse("file:///a"), rotationDegrees = 90)),
            ScannedPagesSaver.restore(arrayListOf(old))
        )
    }

    // ---- the screens ----

    /** Answers the gallery with [gallery]; the camera only when [answerCamera] is called. */
    private inner class FakeRegistry(private val gallery: List<Uri> = emptyList()) : ActivityResultRegistry() {
        var cameraRequest = -1
        lateinit var cameraUri: Uri

        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
        ) {
            if (contract is ActivityResultContracts.PickMultipleVisualMedia) dispatchResult(requestCode, gallery)
            if (contract is ActivityResultContracts.TakePicture) {
                cameraRequest = requestCode
                cameraUri = input as Uri
            }
        }

        fun answerCamera() = compose.runOnUiThread { dispatchResult(cameraRequest, true) }
    }

    private fun show(registry: ActivityResultRegistry, screen: @Composable () -> Unit) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        tester.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { screen() }
            }
        }
    }

    private fun photos(count: Int): List<Uri> = List(count) { i ->
        val file = File(app.cacheDir, "restore_$i.png")
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Uri.fromFile(file)
    }

    private fun waitForTag(tag: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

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

    private fun checkPagesSurvive(galleryButton: String, screen: @Composable () -> Unit) {
        show(FakeRegistry(photos(2)), screen)
        tester.emulateSavedInstanceStateRestore() // an empty list restores too
        compose.onNodeWithTag(galleryButton).performClick()
        val label = "${EnglishStrings.onPageLabel} 2 / 2"
        compose.waitUntil(10_000) { shows(label) }
        tester.emulateSavedInstanceStateRestore()
        assertTrue(shows(label))
    }

    private fun checkCameraPhotoSurvives(cameraButton: String, screen: @Composable () -> Unit) {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val registry = FakeRegistry()
        show(registry, screen)
        compose.onNodeWithTag(cameraButton).performClick()
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle() // the scanner reports its failure through the looper
            registry.cameraRequest != -1
        }
        // The camera app is open; the phone is turned; only then the photo is taken.
        tester.emulateSavedInstanceStateRestore()
        registry.answerCamera()
        waitForTag("crop_cancel")
        // The open crop dialog comes back as well.
        tester.emulateSavedInstanceStateRestore()
        waitForTag("crop_cancel")
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitUntil(10_000) { shows("${EnglishStrings.onPageLabel} 1 / 1") }
    }

    @Test
    fun scanner_pagesSurvive() = checkPagesSurvive("scanner_gallery_button") { Scanner() }

    @Test
    fun camera_pagesSurvive() = checkPagesSurvive("camera_empty_gallery_button") { Camera() }

    @Test
    fun scanner_photoTakenWhileThePhoneWasTurned_arrives() =
        checkCameraPhotoSurvives("scanner_camera_button") { Scanner() }

    @Test
    fun camera_photoTakenWhileThePhoneWasTurned_arrives() =
        checkCameraPhotoSurvives("camera_shutter_button") { Camera() }

    @Test
    fun imagesToPdf_photosSurvive() {
        show(FakeRegistry(photos(2))) { ImagesToPdfScreen(false, {}, { _, _, _, _ -> }) }
        compose.onNodeWithTag("images_pick_photos_button").performClick()
        val label = "2 ${EnglishStrings.pagesLabel}"
        compose.waitUntil(10_000) { shows(label) }
        tester.emulateSavedInstanceStateRestore()
        assertTrue(shows(label))
    }

    /** FolioApp does this after a scan was saved, so that the next one starts empty. */
    @Test
    fun aNewKey_startsWithoutTheOldPages() {
        var session by mutableIntStateOf(0)
        show(FakeRegistry(photos(2))) {
            var restored by rememberSaveable { mutableIntStateOf(0) }
            restored = session
            key(restored) { Scanner() }
        }
        compose.onNodeWithTag("scanner_gallery_button").performClick()
        val label = "${EnglishStrings.onPageLabel} 2 / 2"
        compose.waitUntil(10_000) { shows(label) }
        compose.runOnUiThread { session = 1 }
        compose.waitForIdle()
        assertTrue(!shows(label))
        tester.emulateSavedInstanceStateRestore()
        assertTrue(!shows(label))
    }

    // ---- an import that is running ----

    @Test
    fun anInterruptedImport_startsAgain_andDeliversOnce() {
        val delivered = mutableListOf<List<Uri>>()
        val calls = mutableListOf<Uri>()
        var interrupted = 0
        var importing = false
        var hang = true
        lateinit var import: (List<Uri>) -> Unit
        tester.setContent {
            val importer = rememberPhotoImporter(
                normalize = { _, uri ->
                    calls += uri
                    if (hang) try { awaitCancellation() } finally { interrupted++ }
                    Uri.parse("$uri/upright")
                },
                onImported = { uris, _ -> delivered += uris }
            )
            importing = importer.isImporting
            import = importer.import
        }
        val a = Uri.parse("file:///a")
        val b = Uri.parse("file:///b")
        compose.runOnUiThread { import(listOf(a, b)); import(listOf(a, b)) } // the same photos twice
        compose.waitForIdle()
        assertTrue(importing)
        assertEquals(listOf(a), calls)

        hang = false
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals("the old run was cancelled", 1, interrupted)
        val upright = listOf(Uri.parse("file:///a/upright"), Uri.parse("file:///b/upright"))
        assertEquals(listOf(upright, upright), delivered)
        assertTrue("no longer busy", !importing)
    }

    // ---- the crops of a batch ----

    private val crop = ImportCrop(full.crop, needsReview = false)
    private val noEdges = ImportCrop(null, needsReview = true)

    private class Batches {
        val delivered = mutableListOf<List<Pair<Uri, ImportCrop?>>>()
        val cropped = mutableListOf<Uri>()
        lateinit var import: (List<Uri>) -> Unit
    }

    private fun importerContent(autoCrop: Boolean, suggest: suspend (Uri) -> ImportCrop): Batches {
        val batches = Batches()
        tester.setContent {
            val importer = rememberPhotoImporter(
                normalize = { _, uri -> uri },
                autoCrop = autoCrop,
                suggestCrop = { _, uri -> batches.cropped += uri; suggest(uri) },
                onImported = { uris, crops -> batches.delivered += uris.mapIndexed { i, u -> u to crops.getOrNull(i) } }
            )
            batches.import = importer.import
        }
        return batches
    }

    private val three = listOf("a", "b", "c").map { Uri.parse("file:///$it") }

    @Test
    fun aBatch_isDeliveredOnce_inOrder_withItsCrops() {
        val batches = importerContent(autoCrop = true) { if (it == three[1]) noEdges else crop }
        compose.runOnUiThread { batches.import(three) }
        compose.waitForIdle()
        assertEquals(listOf(listOf(three[0] to crop, three[1] to noEdges, three[2] to crop)), batches.delivered)
    }

    @Test
    fun aRecreationInTheMiddleOfCropping_deliversEveryPhotoOnce() {
        var hang = true
        val batches = importerContent(autoCrop = true) {
            if (hang && it == three[1]) awaitCancellation()
            crop
        }
        compose.runOnUiThread { batches.import(three) }
        compose.waitForIdle()
        assertTrue(batches.delivered.isEmpty())
        hang = false
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(listOf(three.map { it to crop }), batches.delivered)
    }

    @Test
    fun aSinglePhoto_getsNoCropAndNoMark() {
        val batches = importerContent(autoCrop = true) { noEdges }
        compose.runOnUiThread { batches.import(three.take(1)) }
        compose.waitForIdle()
        assertEquals(listOf(listOf(three[0] to null)), batches.delivered)
        assertTrue(batches.cropped.isEmpty())
    }

    @Test
    fun withAutoCropOff_aBatchGetsNoCropAndNoMark() {
        val batches = importerContent(autoCrop = false) { noEdges }
        compose.runOnUiThread { batches.import(three) }
        compose.waitForIdle()
        assertEquals(listOf(three.map { it to null }), batches.delivered)
        assertTrue(batches.cropped.isEmpty())
    }
}

/** A phone without the Play Services scanner: the screens fall back to the camera app. */
@Implements(GmsDocumentScanning::class)
class ShadowNoDocumentScanner {
    companion object {
        @JvmStatic
        @Implementation
        fun getClient(options: GmsDocumentScannerOptions): GmsDocumentScanner = object : GmsDocumentScanner {
            override fun getStartScanIntent(activity: Activity): Task<IntentSender> =
                Tasks.forException(IllegalStateException("not available"))

            override fun getOptionalFeatures(): Array<Feature> = emptyArray()
        }
    }
}

/** The real one does not understand Windows paths under Robolectric. */
@Implements(FileProvider::class)
class ShadowFileProvider {
    companion object {
        @JvmStatic
        @Implementation
        fun getUriForFile(context: Context, authority: String, file: File): Uri = Uri.fromFile(file)
    }
}

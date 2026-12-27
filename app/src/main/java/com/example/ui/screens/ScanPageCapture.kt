package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.pdf.PdfEngine
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.rememberDocumentScanLauncher
import kotlinx.coroutines.launch

private const val SCAN_PAGE_LIMIT = 30

/** Says on [snackbar] that no photo could be taken. */
@Composable
internal fun rememberCaptureFailure(snackbar: SnackbarHostState): () -> Unit {
    val message = LocalAppStrings.current.scanCaptureFailed()
    val scope = rememberCoroutineScope()
    return { scope.launch { snackbar.showSnackbar(message) } }
}

/** See [rememberPageCapture]. */
internal class PageCapture(
    val add: () -> Unit,
    val retake: (pageId: String) -> Unit,
    val cameraDenied: Boolean
)

/**
 * Takes new pages, or a new photo for one page, with the document scanner; without it, with the
 * camera app. Scanner pages go to [onScanned] or [onScanRetaken]; camera photos go through
 * [importer]. Which page is being retaken is saved state: it survives the activity being
 * recreated behind the camera, and is forgotten when the capture is cancelled or denied, or
 * cannot be launched ([onFailed]).
 */
@Composable
internal fun rememberPageCapture(
    importer: PhotoImporter,
    onScanned: (List<Uri>) -> Unit,
    onScanRetaken: (pageId: String, uri: Uri) -> Unit,
    onFailed: () -> Unit
): PageCapture {
    val context = LocalContext.current
    var retakeId by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraDenied by remember { mutableStateOf(false) }
    // The camera (or its permission) was asked for and does not cover the screen yet: another tap
    // now would open it twice and lose which page is retaken. Not saved, and over as soon as the
    // screen is resumed again, so a result that never comes cannot leave the buttons dead.
    var cameraOpening by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME, LocalLifecycleOwner.current) { cameraOpening = false }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = cameraUri
        val pageId = retakeId
        cameraUri = null
        retakeId = null
        cameraOpening = false
        if (success && uri != null) {
            if (pageId == null) importer.import(listOf(uri)) else importer.replace(pageId, uri)
        }
    }

    // A launch throws without a camera app, and from the launchers of a screen that was recreated
    // while the scanner was still deciding whether it is there.
    fun launchOrGiveUp(launch: () -> Unit) {
        cameraOpening = true
        try {
            launch()
        } catch (_: Exception) {
            cameraOpening = false
            cameraUri = null
            retakeId = null
            onFailed()
        }
    }

    fun launchCamera() = launchOrGiveUp {
        val uri = PdfEngine.createCameraCaptureUri(context)
        cameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraDenied = !granted
        if (granted) {
            launchCamera()
        } else {
            cameraOpening = false
            retakeId = null
        }
    }

    val scanLauncher = rememberDocumentScanLauncher(
        onPagesCaptured = { uris ->
            val pageId = retakeId
            retakeId = null
            if (pageId == null) onScanned(uris)
            else uris.firstOrNull()?.let { onScanRetaken(pageId, it) }
        },
        onUnavailable = {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                cameraDenied = false
                launchCamera()
            } else {
                launchOrGiveUp { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
            }
        },
        onCancelled = { retakeId = null }
    )

    return PageCapture(
        add = { if (!cameraOpening) scanLauncher(SCAN_PAGE_LIMIT) { retakeId = null } },
        retake = { pageId -> if (!cameraOpening) scanLauncher(1) { retakeId = pageId } },
        cameraDenied = cameraDenied
    )
}

package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.pdf.PdfEngine
import com.example.ui.rememberDocumentScanLauncher

private const val SCAN_PAGE_LIMIT = 30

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
 * recreated behind the camera, and is forgotten when the capture is cancelled or denied.
 */
@Composable
internal fun rememberPageCapture(
    importer: PhotoImporter,
    onScanned: (List<Uri>) -> Unit,
    onScanRetaken: (pageId: String, uri: Uri) -> Unit
): PageCapture {
    val context = LocalContext.current
    var retakeId by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraDenied by remember { mutableStateOf(false) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = cameraUri
        val pageId = retakeId
        cameraUri = null
        retakeId = null
        if (success && uri != null) {
            if (pageId == null) importer.import(listOf(uri)) else importer.replace(pageId, uri)
        }
    }

    val launchCamera = {
        val uri = PdfEngine.createCameraCaptureUri(context)
        cameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraDenied = !granted
        if (granted) launchCamera() else retakeId = null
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
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        },
        onCancelled = { retakeId = null }
    )

    return PageCapture(
        add = { scanLauncher(SCAN_PAGE_LIMIT) { retakeId = null } },
        retake = { pageId -> scanLauncher(1) { retakeId = pageId } },
        cameraDenied = cameraDenied
    )
}

package com.example.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Options for the ML Kit Document Scanner: gallery import allowed, capped at 30 pages (matching
 * the legacy gallery picker's `maxItems = 30`), JPEG page output, full scanner UI (review,
 * reorder, retake).
 */
fun createDocumentScannerOptions(): GmsDocumentScannerOptions =
    GmsDocumentScannerOptions.Builder()
        .setGalleryImportAllowed(true)
        .setPageLimit(30)
        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .build()

/**
 * Remembers a launcher for Google's ML Kit Document Scanner (edge detection + perspective
 * correction). Calling the returned lambda attempts to start the scanner:
 * - [onPagesCaptured] fires with the ordered list of scanned page image URIs once the user
 *   finishes the scan flow (an empty list if they backed out after selecting zero pages).
 * - [onUnavailable] fires only if the scanner intent itself could not be obtained or launched
 *   (e.g. the Play Services module isn't installed/available) — never when the user simply
 *   cancels a scan that did launch.
 */
@Composable
fun rememberDocumentScanLauncher(
    onPagesCaptured: (List<Uri>) -> Unit,
    onUnavailable: () -> Unit
): () -> Unit {
    val context = LocalContext.current
    val activity = context as Activity

    // Guards against a double-tap on the capture button starting two scanner sessions before
    // the first scan's result comes back (which could open two scanner activities and
    // potentially append pages twice). Plain Compose State (rather than a bare `var`) is used
    // only because it needs to survive recomposition between the launch and its eventual
    // result/failure callback; nothing here reads it for rendering, so it never triggers a
    // recomposition of its own.
    var isLaunching by remember { mutableStateOf(false) }

    val activityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages.orEmpty().map { it.imageUri }
            onPagesCaptured(uris)
        }
        // Any other resultCode (including RESULT_CANCELED) means the user cancelled a scan that
        // did launch successfully — not an "unavailable" scanner, so no callback fires here.
        isLaunching = false
    }

    return {
        if (isLaunching) {
            // A scan is already in flight (e.g. a second tap before the first result/failure
            // callback landed) — ignore this call rather than starting a second session.
        } else {
            isLaunching = true
            GmsDocumentScanning.getClient(createDocumentScannerOptions())
                .getStartScanIntent(activity)
                .addOnSuccessListener { intentSender ->
                    try {
                        activityLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    } catch (e: Exception) {
                        // The intent itself could not be launched (e.g. ActivityNotFoundException) —
                        // route to the same fallback as a getStartScanIntent failure instead of
                        // crashing, and release the guard since no result/failure callback will
                        // fire for this attempt.
                        isLaunching = false
                        onUnavailable()
                    }
                }
                .addOnFailureListener {
                    isLaunching = false
                    onUnavailable()
                }
        }
    }
}

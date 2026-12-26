package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

// What the scanner screens keep when the activity is recreated (the phone is turned, also behind
// the camera app). Only strings and numbers are saved, never bitmaps: the images are files.

/** Each page is a list of its fields; the crop is its last field, 8 numbers or none. */
internal val ScannedPagesSaver = Saver<List<ScannedPageItem>, ArrayList<ArrayList<Any?>>>(
    save = { pages ->
        pages.mapTo(ArrayList()) { page ->
            arrayListOf(
                page.id, page.uri.toString(), page.rotationDegrees, page.filterMode.name,
                page.filterIntensityPercent, page.sharpenPercent,
                page.crop?.run {
                    floatArrayOf(
                        topLeft.x, topLeft.y, topRight.x, topRight.y,
                        bottomRight.x, bottomRight.y, bottomLeft.x, bottomLeft.y
                    )
                }
            )
        }
    },
    restore = { saved ->
        saved.map { f ->
            ScannedPageItem(
                id = f[0] as String,
                uri = (f[1] as String).toUri(),
                rotationDegrees = f[2] as Int,
                filterMode = ScanFilterMode.values().firstOrNull { it.name == f[3] as String } ?: ScanFilterMode.CLEAN,
                filterIntensityPercent = f[4] as Int,
                sharpenPercent = f[5] as Int,
                crop = (f[6] as FloatArray?)?.let {
                    CropQuad(
                        CropPoint(it[0], it[1]), CropPoint(it[2], it[3]),
                        CropPoint(it[4], it[5]), CropPoint(it[6], it[7])
                    )
                }
            )
        }
    }
)

internal val UriListSaver = Saver<List<Uri>, ArrayList<String>>(
    save = { uris -> uris.mapTo(ArrayList()) { it.toString() } },
    restore = { saved -> saved.map { it.toUri() } }
)

/** See [rememberPhotoImporter]. */
internal class PhotoImporter(val isImporting: Boolean, val import: (List<Uri>) -> Unit)

/**
 * Makes new photos upright ([PdfEngine.normalizeImportedImage]) in the background, one batch at a
 * time, and hands each finished batch to [onImported]. The waiting batches are saved state: when
 * the activity is recreated during an import, the running one is cancelled and started again, so
 * no photo is lost. A file it had already written is then unused and goes with the 24 h sweep.
 */
@Composable
internal fun rememberPhotoImporter(
    normalize: suspend (Context, Uri) -> Uri = { context, uri -> PdfEngine.normalizeImportedImage(context, uri) },
    onImported: (List<Uri>) -> Unit
): PhotoImporter {
    val context = LocalContext.current
    val deliver by rememberUpdatedState(onImported)
    // Each batch is its own id (two batches can hold the same photos) followed by its uris.
    var batches by rememberSaveable { mutableStateOf(ArrayList<ArrayList<String>>()) }

    val current = batches.firstOrNull()
    LaunchedEffect(current?.first()) {
        if (current == null) return@LaunchedEffect
        val upright = current.drop(1).map { normalize(context, it.toUri()) }
        // Together and on the main thread, where the state is saved: a saved state never holds the
        // batch twice or not at all. Explicit, because Compose tests resume an effect on the
        // background thread, and a write from there during a recomposition was sometimes missed.
        withContext(Dispatchers.Main.immediate) {
            deliver(upright)
            batches = ArrayList(batches.drop(1))
        }
    }
    val import = remember {
        { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                val batch = arrayListOf(UUID.randomUUID().toString())
                uris.mapTo(batch) { it.toString() }
                batches = ArrayList(batches).apply { add(batch) }
            }
        }
    }
    return PhotoImporter(isImporting = current != null, import = import)
}

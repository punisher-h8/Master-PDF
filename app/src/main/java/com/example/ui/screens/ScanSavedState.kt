package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.example.pdf.suggestQuad
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

// What the scanner screens keep when the activity is recreated (the phone is turned, also behind
// the camera app). Only strings and numbers are saved, never bitmaps: the images are files.

/** Each page is a list of its fields; the crop is 8 numbers or none. Old lists have no 8th field. */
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
                },
                page.cropNeedsReview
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
                },
                cropNeedsReview = f.getOrNull(7) as? Boolean ?: false
            )
        }
    }
)

internal val UriListSaver = Saver<List<Uri>, ArrayList<String>>(
    save = { uris -> uris.mapTo(ArrayList()) { it.toString() } },
    restore = { saved -> saved.map { it.toUri() } }
)

/** What was found for one photo of a batch: a crop, or that the user should check it. */
data class ImportCrop(val quad: CropQuad?, val needsReview: Boolean)

private const val IMPORT_CROP_DECODE_MAX_SIDE = 640

/**
 * Looks for the page in the upright photo at [uri], on a small decode, off the main thread.
 * Anything but a found page (also an unreadable photo) asks for a check; only cancellation
 * is thrown.
 */
suspend fun suggestImportCrop(
    context: Context,
    uri: Uri,
    decode: (Context, Uri) -> Bitmap? = { c, u -> PdfEngine.decodePreviewSource(c, u, IMPORT_CROP_DECODE_MAX_SIDE) }
): ImportCrop = withContext(Dispatchers.Default) {
    val quad = try {
        decode(context, uri)?.let { bitmap ->
            try {
                PdfEngine.suggestQuad(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
    if (quad != null && quad != CropQuad.full() && quad.isUsable()) ImportCrop(quad, needsReview = false)
    else ImportCrop(null, needsReview = true)
}

/** Whether [uri] is an image: only its size is read, off the main thread. */
private suspend fun isReadablePhoto(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    } catch (_: Exception) {
        // The size stays unknown.
    }
    bounds.outWidth > 0 && bounds.outHeight > 0
}

/** Marks the layout of a saved batch: id, this, whether to crop, the retaken page, the uris. */
private const val BATCH_LAYOUT = "v2"

/** A waiting batch of photos; [target] is the page it retakes, null for new pages. */
internal class ImportBatch(val crop: Boolean, val target: String?, val photos: List<String>)

/**
 * Reads a saved batch. One from an older version (the app was updated during an import) has no
 * mark: it is its id followed by its uris, maybe with a crop flag between. Its photos are kept
 * as new, uncropped pages.
 */
internal fun readImportBatch(saved: List<String>): ImportBatch =
    if (saved.size >= 4 && saved[1] == BATCH_LAYOUT) {
        ImportBatch(saved[2].toBoolean(), saved[3].ifEmpty { null }, saved.drop(4))
    } else {
        // Of an old batch's fields only the uris have a colon.
        ImportBatch(false, null, saved.drop(1).filter { ':' in it })
    }

/** See [rememberPhotoImporter]. */
internal class PhotoImporter(
    val isImporting: Boolean,
    val import: (List<Uri>) -> Unit,
    val replace: (pageId: String, uri: Uri) -> Unit
)

/**
 * Makes new photos upright ([PdfEngine.normalizeImportedImage]) in the background, one batch at a
 * time, and hands each finished batch to [onImported]. The waiting batches are saved state: when
 * the activity is recreated during an import, the running one is cancelled and started again, so
 * no photo is lost. A file it had already written is then unused and goes with the 24 h sweep.
 *
 * With [autoCrop] (read when the batch is added) every photo of a batch of two or more comes with
 * its [ImportCrop], in the same order; otherwise the crops are empty.
 *
 * A retake ([PhotoImporter.replace]) is a batch of one photo for a page; it goes to [onRetaken],
 * or, if the photo cannot be read, to [onRetakeFailed], so that the page keeps its old one.
 */
@Composable
internal fun rememberPhotoImporter(
    normalize: suspend (Context, Uri) -> Uri = { context, uri -> PdfEngine.normalizeImportedImage(context, uri) },
    autoCrop: Boolean = false,
    suggestCrop: suspend (Context, Uri) -> ImportCrop = { context, uri -> suggestImportCrop(context, uri) },
    readable: suspend (Context, Uri) -> Boolean = ::isReadablePhoto,
    onRetaken: (pageId: String, uri: Uri) -> Unit = { _, _ -> },
    onRetakeFailed: () -> Unit = {},
    onImported: (uris: List<Uri>, crops: List<ImportCrop>) -> Unit
): PhotoImporter {
    val context = LocalContext.current
    val deliver by rememberUpdatedState(onImported)
    val cropWanted by rememberUpdatedState(autoCrop)
    val retaken by rememberUpdatedState(onRetaken)
    val retakeFailed by rememberUpdatedState(onRetakeFailed)
    // Each batch is its own id (two batches can hold the same photos) and the rest that
    // [readImportBatch] reads.
    var batches by rememberSaveable { mutableStateOf(ArrayList<ArrayList<String>>()) }

    val current = batches.firstOrNull()
    LaunchedEffect(current?.first()) {
        if (current == null) return@LaunchedEffect
        val batch = readImportBatch(current)
        val target = batch.target
        val photos = batch.photos
        val crop = batch.crop && photos.size > 1
        val upright = ArrayList<Uri>()
        val crops = ArrayList<ImportCrop>()
        for (photo in photos) {
            val uri = normalize(context, photo.toUri())
            upright.add(uri)
            if (crop) crops.add(suggestCrop(context, uri))
        }
        val usable = target == null || upright.all { readable(context, it) }
        // Together and on the main thread, where the state is saved: a saved state never holds the
        // batch twice or not at all. Explicit, because Compose tests resume an effect on the
        // background thread, and a write from there during a recomposition was sometimes missed.
        withContext(Dispatchers.Main.immediate) {
            if (upright.isNotEmpty()) {
                if (target == null) deliver(upright, crops)
                else if (usable) retaken(target, upright.first())
                else retakeFailed()
            }
            batches = ArrayList(batches.drop(1))
        }
    }
    val enqueue = remember {
        { uris: List<Uri>, target: String ->
            if (uris.isNotEmpty()) {
                val batch = arrayListOf(UUID.randomUUID().toString(), BATCH_LAYOUT, cropWanted.toString(), target)
                uris.mapTo(batch) { it.toString() }
                batches = ArrayList(batches).apply { add(batch) }
            }
        }
    }
    return PhotoImporter(
        isImporting = current != null,
        import = remember { { uris: List<Uri> -> enqueue(uris, "") } },
        replace = remember { { pageId: String, uri: Uri -> enqueue(listOf(uri), pageId) } }
    )
}

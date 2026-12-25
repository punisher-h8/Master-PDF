package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Slider drags re-render at most this often (a superseded run is cancelled by the new key). */
private const val PREVIEW_DEBOUNCE_MS = 150L

/** What the processed preview was rendered from. */
internal data class PreviewKey(
    val uriString: String,
    val rotationDegrees: Int,
    val filterMode: ScanFilterMode,
    val intensityPercent: Int,
    val sharpenPercent: Int,
    val crop: CropQuad?
) {
    /** Same page: same image and same crop. A different crop is a different picture. */
    fun samePage(other: PreviewKey) = uriString == other.uriString && crop == other.crop

    /** Same page, rotation and filter: only the intensity or sharpness differ. */
    fun sameLook(other: PreviewKey) =
        samePage(other) && rotationDegrees == other.rotationDegrees && filterMode == other.filterMode
}

/**
 * Slider drags on the look that is already shown wait [PREVIEW_DEBOUNCE_MS]; the first render,
 * a new page or crop, and a chip tap (filter or rotation) start at once.
 */
internal fun shouldDebouncePreview(shown: PreviewKey?, next: PreviewKey): Boolean =
    shown != null && shown.sameLook(next)

/** The processed bitmap stays on screen while a new look of the SAME page is computed. */
internal fun canShowProcessed(shown: PreviewKey?, current: PreviewKey): Boolean =
    shown != null && shown.samePage(current)

private fun ScannedPageItem.previewKey() = PreviewKey(
    uri.toString(), rotationDegrees, filterMode, filterIntensityPercent, sharpenPercent, crop
)

/** One render at a time: each one holds tens of MB (decode, scaled copy, filter temporaries). */
private val renderLock = Mutex()

/**
 * Renders on the default dispatcher, one at a time. A superseded job that is still waiting for
 * its turn leaves at once (the lock is cancellable and the check follows it). Any failure,
 * including running out of memory, gives null so the placeholder stays; nothing is logged.
 */
private suspend fun renderPreview(context: Context, item: ScannedPageItem): Bitmap? =
    withContext(Dispatchers.Default) {
        renderLock.withLock {
            ensureActive()
            try {
                PdfEngine.renderScanPreview(context, item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

/**
 * The big page preview. It shows the bitmap produced by [PdfEngine.renderScanPreview], i.e. the
 * same pipeline the saved PDF and images use. Rotation is inside it: the processed bitmap is
 * never rotated again. For a new page, or before anything has been shown, the old Coil image
 * with the colour-matrix approximation (and its own rotation) is the placeholder.
 *
 * Known and accepted: the pixel radii of the older filters (shadow removal, auto enhance, black
 * and white) are fixed in pixels, so on this 1400 px preview they look slightly different from
 * the export size. This is to be checked on the phone.
 *
 * Memory: only the latest processed bitmap (longest side 1400) is kept, as an [ImageBitmap] in
 * state. A replaced bitmap is not recycled, because the render thread may still be drawing it;
 * it is dropped and the GC frees it.
 */
@Composable
fun ScanPagePreview(
    item: ScannedPageItem,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    val context = LocalContext.current
    val key = item.previewKey()
    var shown by remember { mutableStateOf<Pair<PreviewKey, ImageBitmap>?>(null) }

    LaunchedEffect(key) {
        if (shouldDebouncePreview(shown?.first, key)) delay(PREVIEW_DEBOUNCE_MS)
        val bitmap = renderPreview(context, item) ?: return@LaunchedEffect
        shown = key to bitmap.asImageBitmap()
    }

    val current = shown
    val usable = current != null && canShowProcessed(current.first, key)
    if (usable) {
        Image(
            bitmap = current.second,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else {
        val matrix = remember(item.filterMode, item.filterIntensityPercent) {
            ColorMatrix(
                PdfEngine.lerpColorMatrix(
                    PdfEngine.scanFilterColorMatrix(item.filterMode),
                    item.filterIntensityPercent
                ).array
            )
        }
        AsyncImage(
            model = item.uri,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.colorMatrix(matrix),
            modifier = modifier.graphicsLayer { rotationZ = item.rotationDegrees.toFloat() }
        )
    }
}

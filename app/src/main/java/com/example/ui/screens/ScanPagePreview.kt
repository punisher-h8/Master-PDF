package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
internal const val PREVIEW_DEBOUNCE_MS = 150L
private const val PREVIEW_MAX_SIDE = 1400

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

/**
 * The processed bitmap stays on screen while a new filter, intensity or sharpness of the SAME
 * page, crop and rotation is computed. A rotation or crop change never shows the old bitmap.
 */
internal fun canShowProcessed(shown: PreviewKey?, current: PreviewKey): Boolean =
    shown != null && shown.samePage(current) && shown.rotationDegrees == current.rotationDegrees

/**
 * A failed render of a look other than the shown one drops the shown bitmap, so the screen
 * never keeps showing an old filter while the export would apply the new one.
 */
internal fun keepShownAfterFailure(shown: PreviewKey?, failedKey: PreviewKey): Boolean =
    shown != null && shown == failedKey

internal enum class PreviewContent { PROCESSED, PHOTO, PROGRESS, FAILED }

/**
 * What to draw: the processed bitmap when it is this page's, else a placeholder. The raw photo
 * is a placeholder for an uncropped page only: on a cropped one it would flash the parts the
 * user has just cut away, so that page shows progress ([failed]: its render gave nothing).
 */
internal fun previewContent(shown: PreviewKey?, current: PreviewKey, failed: PreviewKey?): PreviewContent = when {
    canShowProcessed(shown, current) -> PreviewContent.PROCESSED
    current.crop == null -> PreviewContent.PHOTO
    failed == current -> PreviewContent.FAILED
    else -> PreviewContent.PROGRESS
}

internal fun ScannedPageItem.previewKey() = PreviewKey(
    uri.toString(), rotationDegrees, filterMode, filterIntensityPercent, sharpenPercent, crop
)

/** One render at a time: each one holds tens of MB (decode, scaled copy, filter temporaries). */
@Volatile
internal var previewRenderLock = Mutex()
    private set

/** Tests only: forgets a render orphaned by an earlier test so it cannot block the next one. */
internal fun resetPreviewQueueForTests() {
    previewRenderLock = Mutex()
    resetThumbnailsForTests()
}

private suspend fun renderPreview(context: Context, item: ScannedPageItem): Bitmap? =
    renderOneAtATime(previewRenderLock, context, item, PREVIEW_MAX_SIDE)

/**
 * Renders on the default dispatcher, one at a time per [lock]. A superseded job that is still waiting for
 * its turn leaves at once (the lock is cancellable and the check follows it). Any failure,
 * including running out of memory, gives null so the placeholder stays; only the exception class name is logged.
 */
internal suspend fun renderOneAtATime(lock: Mutex, context: Context, item: ScannedPageItem, maxSide: Int): Bitmap? =
    withContext(Dispatchers.Default) {
        val scope = this
        lock.withLock {
            ensureActive()
            try {
                // Checks between decode and filter let a superseded render stop early.
                PdfEngine.renderScanPreview(context, item, maxSide, checkpoint = { scope.ensureActive() })
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Class name only: never a page name, uri or image data.
                Log.w("ScanPagePreview", "preview render failed: ${t.javaClass.simpleName}")
                null
            }
        }
    }

/**
 * The big page preview. It shows the bitmap produced by [PdfEngine.renderScanPreview], i.e. the
 * same pipeline the saved PDF and images use. Rotation is inside it: the processed bitmap is
 * never rotated again. For a new page, or before anything has been shown, the old Coil image
 * with the colour-matrix approximation (and its own rotation) is the placeholder; a cropped page
 * shows progress instead (see [previewContent]).
 *
 * Known and accepted: the pixel radii of the older filters (shadow removal, auto enhance, black
 * and white) are fixed in pixels, so on this 1400 px preview they look slightly different from
 * the export size. This is to be checked on the phone.
 *
 * Memory: only the latest processed bitmap (longest side 1400) and, after a compare hold, the
 * latest original one are kept, as [ImageBitmap]s in state. A replaced bitmap is not recycled, because the render thread may still be drawing it;
 * it is dropped and the GC frees it.
 */
@Composable
fun ScanPagePreview(
    item: ScannedPageItem,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    compareOriginal: Boolean = false
) {
    val context = LocalContext.current
    val key = item.previewKey()
    val originalItem = item.asOriginalForCompare()
    val originalKey = originalItem.previewKey()
    var shown by remember { mutableStateOf<Pair<PreviewKey, ImageBitmap>?>(null) }
    // Held compare: its own slot, so the processed bitmap is never shown as "Original" and is
    // still there (no re-render) the moment the button is released.
    var shownOriginal by remember { mutableStateOf<Pair<PreviewKey, ImageBitmap>?>(null) }

    var failed by remember { mutableStateOf<PreviewKey?>(null) }
    var failedOriginal by remember { mutableStateOf<PreviewKey?>(null) }

    LaunchedEffect(key, compareOriginal) {
        // Holding pauses the processed render; releasing restarts it, and it ends at once when
        // the bitmap for this very look is already shown.
        if (compareOriginal || shown?.first == key) return@LaunchedEffect
        if (shouldDebouncePreview(shown?.first, key)) delay(PREVIEW_DEBOUNCE_MS)
        val bitmap = renderPreview(context, item)
        failed = if (bitmap == null) key else null
        if (bitmap != null) {
            shown = key to bitmap.asImageBitmap()
        } else if (!keepShownAfterFailure(shown?.first, key)) {
            shown = null
        }
    }

    // An old page's original bitmap is not kept once the page (image or crop) changes.
    val staleOriginal = shownOriginal
    if (staleOriginal != null && !originalKey.samePage(staleOriginal.first)) shownOriginal = null

    LaunchedEffect(originalKey, compareOriginal) {
        if (!compareOriginal || shownOriginal?.first == originalKey) return@LaunchedEffect
        val bitmap = renderPreview(context, originalItem)
        failedOriginal = if (bitmap == null) originalKey else null
        if (bitmap != null) {
            shownOriginal = originalKey to bitmap.asImageBitmap()
        } else if (!keepShownAfterFailure(shownOriginal?.first, originalKey)) {
            shownOriginal = null
        }
    }

    val displayItem = item.forCompare(compareOriginal)
    val displayKey = if (compareOriginal) originalKey else key
    val current = if (compareOriginal) shownOriginal else shown
    val content = previewContent(
        current?.first, displayKey, if (compareOriginal) failedOriginal else failed
    )
    if (current != null && content == PreviewContent.PROCESSED) {
        Image(
            bitmap = current.second,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else if (content == PreviewContent.PROGRESS) {
        Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else if (content == PreviewContent.FAILED) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.BrokenImage,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp)
            )
        }
    } else {
        val matrix = remember(displayItem.filterMode, displayItem.filterIntensityPercent) {
            ColorMatrix(
                PdfEngine.lerpColorMatrix(
                    PdfEngine.scanFilterColorMatrix(displayItem.filterMode),
                    displayItem.filterIntensityPercent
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

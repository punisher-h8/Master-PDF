package com.example.ui.screens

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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Slider drags re-render at most this often (the previous run is cancelled by the new key). */
private const val PREVIEW_DEBOUNCE_MS = 150L

/** What the processed preview was rendered from. */
private data class PreviewKey(
    val uriString: String,
    val rotationDegrees: Int,
    val filterMode: ScanFilterMode,
    val intensityPercent: Int,
    val sharpenPercent: Int,
    val crop: CropQuad?
)

/** Same page, crop, rotation and filter: only the intensity or sharpness differ. */
private fun PreviewKey.sameLook(other: PreviewKey) =
    uriString == other.uriString &&
        rotationDegrees == other.rotationDegrees &&
        filterMode == other.filterMode &&
        crop == other.crop

private fun ScannedPageItem.previewKey() = PreviewKey(
    uri.toString(), rotationDegrees, filterMode, filterIntensityPercent, sharpenPercent, crop
)

/**
 * The big page preview. It shows the bitmap produced by [PdfEngine.renderScanPreview], i.e. the
 * same code the saved PDF and images use, so the two cannot differ. While that is computed it
 * shows the old Coil image with the colour-matrix approximation (and its own rotation) as a
 * placeholder. The processed bitmap already contains the rotation: it is never rotated again.
 *
 * Memory: only the latest processed bitmap (longest side 1400) is kept, as an [ImageBitmap] in
 * state. A replaced bitmap is not recycled, because the render thread may still be drawing it;
 * it is dropped and the GC frees it. A bitmap whose run was cancelled before it was ever shown
 * is recycled at once, since nothing can be using it.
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
        // A new page, crop, rotation or filter renders at once; slider drags on the page that is
        // already shown are debounced.
        if (shown?.first?.sameLook(key) == true) delay(PREVIEW_DEBOUNCE_MS)
        val bitmap = withContext(Dispatchers.Default) {
            PdfEngine.renderScanPreview(context, item)
        }
        if (bitmap == null) return@LaunchedEffect
        if (!isActive) {
            bitmap.recycle()
            return@LaunchedEffect
        }
        shown = key to bitmap.asImageBitmap()
    }

    val current = shown
    // Intensity and sharpness drags keep the previous result until the new one is ready; a new
    // page, crop, rotation or filter shows the placeholder instead of a stale, wrong-looking image.
    val usable = current != null && current.first.sameLook(key)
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

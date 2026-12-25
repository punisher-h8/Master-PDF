package com.example.ui.screens

import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScannedPageItem
import com.example.pdf.PdfEngine
import com.example.pdf.suggestQuad
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private const val CROP_DECODE_MAX_SIDE = 1200
private val HANDLE_TOUCH_SIZE = 48.dp
private val HANDLE_SIZE = 24.dp

private class CropImage(val bitmap: ImageBitmap, val suggestion: CropQuad)

private enum class CropCorner(
    val tag: String,
    val label: (AppStrings) -> String,
    val of: (CropQuad) -> CropPoint,
    val move: (CropQuad, CropPoint) -> CropQuad
) {
    TOP_LEFT("crop_handle_tl", { it.scanCropTopLeft() }, { it.topLeft }, { q, p -> q.copy(topLeft = p) }),
    TOP_RIGHT("crop_handle_tr", { it.scanCropTopRight() }, { it.topRight }, { q, p -> q.copy(topRight = p) }),
    BOTTOM_RIGHT("crop_handle_br", { it.scanCropBottomRight() }, { it.bottomRight }, { q, p -> q.copy(bottomRight = p) }),
    BOTTOM_LEFT("crop_handle_bl", { it.scanCropBottomLeft() }, { it.bottomLeft }, { q, p -> q.copy(bottomLeft = p) })
}

/**
 * Full-screen crop of one page: the upright image (without the page's rotation) and four corners
 * to drag. Opens with the page's crop, or with [suggestQuad] when it has none. [onApply] gets
 * null for the whole image, i.e. "no crop"; [onDismiss] (cancel or back) leaves the page as it was.
 */
@Composable
fun CropPageDialog(
    item: ScannedPageItem,
    onApply: (CropQuad?) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var image by remember(item.uri) { mutableStateOf<CropImage?>(null) }
    var unreadable by remember(item.uri) { mutableStateOf(false) }
    // Null = no crop, drawn as the full image.
    var quad by remember(item.uri) { mutableStateOf(item.crop) }

    LaunchedEffect(item.uri) {
        val loaded = withContext(Dispatchers.Default) {
            PdfEngine.decodePreviewSource(context, item.uri, CROP_DECODE_MAX_SIDE)?.let {
                CropImage(it.asImageBitmap(), PdfEngine.suggestQuad(it))
            }
        }
        // Already the main thread in the app; for tests, see rememberPhotoImporter.
        withContext(Dispatchers.Main.immediate) {
            if (loaded != null && item.crop == null) quad = loaded.suggestion
            image = loaded
            unreadable = loaded == null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        // Not usePlatformDefaultWidth = false: Compose then sizes the content from the screen, not
        // from the window. The system keeps a dialog's window between the system bars, so the
        // bottom buttons ended up below its edge.
        properties = DialogProperties(usePlatformDefaultWidth = true, decorFitsSystemWindows = false)
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.scanCropHint(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val loaded = image
                    when {
                        loaded != null -> CropArea(
                            bitmap = loaded.bitmap,
                            quad = quad ?: CropQuad.full(),
                            onQuadChange = { quad = it }
                        )
                        unreadable -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BrokenImage,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = strings.scanCropUnreadable(),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        else -> CircularProgressIndicator()
                    }
                }
                CropButtons(
                    applyEnabled = image != null && quad?.isUsable() != false,
                    editEnabled = image != null,
                    // The whole image is the same as no crop.
                    onApply = { onApply(quad.takeIf { it != CropQuad.full() }) },
                    onCancel = onDismiss,
                    onAuto = { quad = image?.suggestion },
                    onReset = { quad = null }
                )
            }
        }
    }
}

/** Apply and Cancel first, then the helpers: two rows, or one on a wide (landscape) screen. */
@Composable
private fun CropButtons(
    applyEnabled: Boolean,
    editEnabled: Boolean,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    onAuto: () -> Unit,
    onReset: () -> Unit
) {
    val strings = LocalAppStrings.current
    val main: @Composable RowScope.() -> Unit = {
        Button(
            enabled = applyEnabled,
            onClick = onApply,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("crop_apply")
        ) { Text(strings.scanCropApply()) }
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("crop_cancel")
        ) { Text(strings.cancel) }
    }
    val helpers: @Composable RowScope.() -> Unit = {
        FilledTonalButton(
            enabled = editEnabled,
            onClick = onAuto,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("crop_auto")
        ) { Text(strings.scanCropAuto()) }
        FilledTonalButton(
            enabled = editEnabled,
            onClick = onReset,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("crop_reset")
        ) { Text(strings.scanCropReset()) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val space = Arrangement.spacedBy(12.dp)
        if (maxWidth >= 560.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
                main()
                helpers()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = space, content = main)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = space, content = helpers)
            }
        }
    }
}

/** The fitted image with the darkened outside, the outline and the handles. */
@Composable
private fun CropArea(bitmap: ImageBitmap, quad: CropQuad, onQuadChange: (CropQuad) -> Unit) {
    // Left is left in every language: the corners belong to the image, not to the text.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            contentAlignment = AbsoluteAlignment.TopLeft,
            modifier = Modifier.fillMaxSize()
        ) {
            // Half a touch target stays free on every side, so a handle on the image's edge is
            // still fully reachable.
            val density = LocalDensity.current
            val margin = with(density) { HANDLE_TOUCH_SIZE.toPx() } / 2f
            val areaWidth = constraints.maxWidth.toFloat()
            val areaHeight = constraints.maxHeight.toFloat()
            val scale = min(
                (areaWidth - 2 * margin) / bitmap.width,
                (areaHeight - 2 * margin) / bitmap.height
            )
            if (scale <= 0f) return@BoxWithConstraints
            val size = Size(bitmap.width * scale, bitmap.height * scale)
            val origin = Offset((areaWidth - size.width) / 2f, (areaHeight - size.height) / 2f)
            val place = Modifier
                .absoluteOffset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                .size(with(density) { size.width.toDp() }, with(density) { size.height.toDp() })

            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = place.testTag("crop_image")
            )

            val shade = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)
            val outline =
                if (quad.isUsable()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            Canvas(modifier = place) {
                fun at(p: CropPoint) = Offset(p.x * this.size.width, p.y * this.size.height)
                val page = Path().apply {
                    val tl = at(quad.topLeft)
                    moveTo(tl.x, tl.y)
                    for (p in listOf(quad.topRight, quad.bottomRight, quad.bottomLeft)) at(p).let { lineTo(it.x, it.y) }
                    close()
                }
                val outside = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, this@Canvas.size))
                    addPath(page)
                }
                drawPath(outside, shade)
                drawPath(page, outline, style = Stroke(width = 2.dp.toPx()))
            }

            for (corner in CropCorner.entries) {
                CropHandle(corner, quad, size, origin, outline, onQuadChange)
            }
        }
    }
}

@Composable
private fun CropHandle(
    corner: CropCorner,
    quad: CropQuad,
    imageSize: Size,
    imageOrigin: Offset,
    color: Color,
    onQuadChange: (CropQuad) -> Unit
) {
    val label = corner.label(LocalAppStrings.current)
    val currentQuad by rememberUpdatedState(quad)
    val currentOnChange by rememberUpdatedState(onQuadChange)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .absoluteOffset {
                val p = corner.of(quad)
                val half = HANDLE_TOUCH_SIZE.toPx() / 2f
                IntOffset(
                    (imageOrigin.x + p.x * imageSize.width - half).roundToInt(),
                    (imageOrigin.y + p.y * imageSize.height - half).roundToInt()
                )
            }
            .size(HANDLE_TOUCH_SIZE)
            .systemGestureExclusion()
            .testTag(corner.tag)
            .semantics { contentDescription = label }
            .pointerInput(corner, imageSize) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    // Where the finger has taken the corner, in image fractions and not clamped:
                    // a corner stopped at the edge waits there until the finger comes back.
                    val start = corner.of(currentQuad)
                    var x = start.x
                    var y = start.y
                    drag(down.id) { change ->
                        val delta = change.positionChange()
                        change.consume()
                        x += delta.x / imageSize.width
                        y += delta.y / imageSize.height
                        val point = CropPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
                        currentOnChange(corner.move(currentQuad, point))
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .size(HANDLE_SIZE)
                .background(color, CircleShape)
                .border(3.dp, MaterialTheme.colorScheme.surface, CircleShape)
        )
    }
}

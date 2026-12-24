package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.InkStroke
import com.example.data.NormalizedPoint
import com.example.data.inkPressureWidthScale
import com.example.data.PdfBookmarkEntity
import com.example.data.ReadingMode
import com.example.pdf.PdfSessionRenderer
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.HighlighterAmber
import com.example.ui.theme.HighlighterMint
import com.example.ui.theme.InkPenCharcoal
import com.example.ui.theme.InkPenCobalt
import com.example.ui.theme.InkPenCrimson
import java.util.Locale
import kotlin.math.roundToInt

enum class InkToolPreset(
    val label: String,
    val color: Color,
    val widthFraction: Float,
    val isHighlighter: Boolean
) {
    CRIMSON_PEN("Crimson", InkPenCrimson, 0.0065f, false),
    COBALT_PEN("Cobalt", InkPenCobalt, 0.0065f, false),
    CHARCOAL_PEN("Ink", InkPenCharcoal, 0.006f, false),
    AMBER_HIGHLIGHT("Amber", HighlighterAmber, 0.028f, true),
    MINT_HIGHLIGHT("Mint", HighlighterMint, 0.028f, true)
}

fun readingModeColorFilter(mode: ReadingMode): ColorFilter? {
    return when (mode) {
        ReadingMode.DAYLIGHT -> null
        ReadingMode.SEPIA -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.96f, 0f, 0f, 0f, 0f,
                    0f, 0.91f, 0f, 0f, 0f,
                    0f, 0f, 0.81f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ReadingMode.NIGHT_INK -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 236f,
                    0f, -0.88f, 0f, 0f, 232f,
                    0f, 0f, -0.88f, 0f, 224f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
}

@Composable
fun PageInkOverlay(
    strokes: List<InkStroke>,
    isDrawingEnabled: Boolean,
    activeTool: InkToolPreset,
    onStrokeCompleted: (InkStroke) -> Unit,
    modifier: Modifier = Modifier
) {
    var activePoints by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
    // The gesture handler lives through recompositions. Calling the callback it started with would
    // add each stroke to the strokes of that time and so drop the ones drawn since.
    val currentOnStrokeCompleted by rememberUpdatedState(onStrokeCompleted)

    val drawModifier = if (isDrawingEnabled) {
        modifier.pointerInput(activeTool) {
            detectDragGestures(
                onDragStart = { offset ->
                    val w = size.width.coerceAtLeast(1)
                    val h = size.height.coerceAtLeast(1)
                    activePoints = listOf(
                        NormalizedPoint(
                            (offset.x / w).coerceIn(0f, 1f),
                            (offset.y / h).coerceIn(0f, 1f)
                        )
                    )
                },
                onDrag = { change, _ ->
                    change.consume()
                    val w = size.width.coerceAtLeast(1)
                    val h = size.height.coerceAtLeast(1)
                    val pos = change.position
                    // change.pressure reflects real stylus pressure on devices/pens that report
                    // it (e.g. S Pen); it's a constant 1f for a plain finger/mouse, which keeps
                    // the stroke at its normal width exactly as before this field existed.
                    val pt = NormalizedPoint(
                        (pos.x / w).coerceIn(0f, 1f),
                        (pos.y / h).coerceIn(0f, 1f),
                        change.pressure
                    )
                    activePoints = activePoints + pt
                },
                onDragEnd = {
                    if (activePoints.isNotEmpty()) {
                        currentOnStrokeCompleted(
                            InkStroke(
                                points = activePoints,
                                colorArgb = activeTool.color.toArgb(),
                                widthFraction = activeTool.widthFraction,
                                isHighlighter = activeTool.isHighlighter
                            )
                        )
                    }
                    activePoints = emptyList()
                },
                onDragCancel = {
                    activePoints = emptyList()
                }
            )
        }
    } else {
        modifier
    }

    Canvas(modifier = drawModifier) {
        val allStrokes = if (activePoints.isNotEmpty()) {
            strokes + InkStroke(
                points = activePoints,
                colorArgb = activeTool.color.toArgb(),
                widthFraction = activeTool.widthFraction,
                isHighlighter = activeTool.isHighlighter
            )
        } else {
            strokes
        }

        for (stroke in allStrokes) {
            if (stroke.points.isEmpty()) continue
            val strokePx = (stroke.widthFraction * size.width).coerceAtLeast(3f)
            val color = Color(stroke.colorArgb)
            if (stroke.points.size == 1) {
                val p = stroke.points.first()
                drawCircle(
                    color = color,
                    radius = (strokePx * inkPressureWidthScale(p.pressure)) / 2f,
                    center = Offset(p.x * size.width, p.y * size.height)
                )
            } else {
                // Drawn as separate round-capped segments, each its own width scaled by that
                // segment's pressure, rather than one Path with a single constant width — this
                // is what makes a pressure-sensitive stylus stroke actually taper/thicken.
                for (idx in 1 until stroke.points.size) {
                    val from = stroke.points[idx - 1]
                    val to = stroke.points[idx]
                    val segmentWidth = (strokePx * inkPressureWidthScale(to.pressure)).coerceAtLeast(2f)
                    drawLine(
                        color = color,
                        start = Offset(from.x * size.width, from.y * size.height),
                        end = Offset(to.x * size.width, to.y * size.height),
                        strokeWidth = segmentWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

@Composable
fun MarkupDockBar(
    activeTool: InkToolPreset,
    canUndo: Boolean,
    hasAnyAnnotations: Boolean,
    isBusy: Boolean,
    onSelectTool: (InkToolPreset) -> Unit,
    onUndo: () -> Unit,
    onClearPage: () -> Unit,
    onExportAnnotated: () -> Unit,
    onDoneMarkup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InkToolPreset.entries.forEach { preset ->
                        val selected = preset == activeTool
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(preset.color.copy(alpha = if (preset.isHighlighter) 0.75f else 1f))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable { onSelectTool(preset) }
                                .testTag("markup_tool_${preset.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = preset.label,
                                    tint = if (preset.isHighlighter) Color(0xFF1A1918) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onUndo,
                        enabled = canUndo,
                        modifier = Modifier.testTag("markup_undo_button")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = strings.readerUndo
                        )
                    }
                    IconButton(
                        onClick = onClearPage,
                        enabled = canUndo,
                        modifier = Modifier.testTag("markup_clear_button")
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = strings.readerClearPage
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onExportAnnotated,
                    enabled = hasAnyAnnotations && !isBusy,
                    modifier = Modifier.testTag("markup_export_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.SaveAs, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.readerExportAnnotated)
                }

                Button(
                    onClick = onDoneMarkup,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("markup_done_button")
                ) {
                    Text(strings.done)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageNavigatorSheet(
    renderer: PdfSessionRenderer,
    currentPage: Int,
    bookmarkedPages: Set<Int>,
    onSelectPage: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var sliderVal by remember(currentPage) { mutableFloatStateOf(currentPage.toFloat()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.readerJumpToPage,
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "%02d / %02d".format(Locale.US, sliderVal.roundToInt() + 1, renderer.pageCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (renderer.pageCount > 1) {
                Slider(
                    value = sliderVal,
                    onValueChange = { sliderVal = it },
                    onValueChangeFinished = {
                        onSelectPage(sliderVal.roundToInt().coerceIn(0, renderer.pageCount - 1))
                    },
                    valueRange = 0f..(renderer.pageCount - 1).toFloat(),
                    modifier = Modifier.testTag("page_scrubber_slider")
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
            ) {
                items(renderer.pageCount) { pageIndex ->
                    PageThumbnailTile(
                        renderer = renderer,
                        pageIndex = pageIndex,
                        isCurrent = pageIndex == currentPage,
                        isBookmarked = pageIndex in bookmarkedPages,
                        onClick = {
                            onSelectPage(pageIndex)
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PageThumbnailTile(
    renderer: PdfSessionRenderer,
    pageIndex: Int,
    isCurrent: Boolean,
    isBookmarked: Boolean,
    onClick: () -> Unit
) {
    val strings = LocalAppStrings.current
    var thumb by remember(renderer, pageIndex) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(renderer, pageIndex) {
        thumb = renderer.renderPage(pageIndex, 280)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag("page_thumb_$pageIndex")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = if (isCurrent) 2.5.dp else 1.dp,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(10.dp)
                )
                .background(Color.White)
        ) {
            thumb?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "${strings.onPageLabel} ${pageIndex + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (isBookmarked) {
                Icon(
                    imageVector = Icons.Filled.Bookmark,
                    contentDescription = strings.readerMark,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(16.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "%02d".format(Locale.US, pageIndex + 1),
            style = MaterialTheme.typography.labelSmall,
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun BookmarkPageDialog(
    pageIndex: Int,
    existing: PdfBookmarkEntity?,
    onDismiss: () -> Unit,
    onSave: (label: String, note: String) -> Unit,
    onRemove: (() -> Unit)?
) {
    val strings = LocalAppStrings.current
    var label by remember(existing, pageIndex) {
        mutableStateOf(existing?.label ?: "${strings.onPageLabel} ${pageIndex + 1}")
    }
    var note by remember(existing) {
        mutableStateOf(existing?.note ?: "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (existing != null) "${strings.editBookmarkTitle} (${pageIndex + 1})"
                else "${strings.bookmarkPageTitle} ${pageIndex + 1}"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(strings.bookmarkLabelField) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bookmark_label_input")
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(strings.bookmarkNoteField) },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bookmark_note_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label, note) },
                modifier = Modifier.testTag("bookmark_save_button")
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onRemove != null) {
                    TextButton(
                        onClick = onRemove,
                        modifier = Modifier.testTag("bookmark_remove_button")
                    ) {
                        Text(strings.delete, color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(strings.cancel)
                }
            }
        }
    )
}

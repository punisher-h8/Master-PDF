package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import com.example.data.ScannedPageItem
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EDGE_ZONE = 56.dp
private val EDGE_SCROLL_PER_SECOND = 900.dp

/**
 * Every page as a thumbnail, full-screen. Tapping one opens it ([onOpen]); a long press lifts it
 * and dragging moves it ([onMove], once, when it is dropped). The select button starts choosing
 * pages to delete ([onDelete]); while choosing there is no dragging, so the two never compete.
 * With one page chosen the header has buttons that move it: the way to reorder without a drag.
 * [snackbarHost] is where the Undo of a delete appears. Closes itself when no page is left.
 */
@Composable
fun ScanPagesGrid(
    pages: List<ScannedPageItem>,
    activeId: String?,
    onOpen: (id: String) -> Unit,
    onMove: (id: String, toIndex: Int) -> Unit,
    onDelete: (ids: Set<String>) -> Unit,
    onClose: () -> Unit,
    snackbarHost: @Composable () -> Unit = {}
) {
    // Null = not selecting.
    var selection by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val selected = remember(pages, selection) {
        selection?.let { ids -> pages.mapNotNullTo(LinkedHashSet()) { page -> page.id.takeIf { it in ids } } }
    }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(pages.isEmpty()) {
        // Already the main thread in the app; for tests, see rememberPhotoImporter.
        if (pages.isEmpty()) withContext(Dispatchers.Main.immediate) { close() }
    }
    val leave = { if (selection != null) selection = null else onClose() }

    FullScreenDialog(onDismissRequest = leave) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            GridHeader(
                pageCount = pages.size,
                selectedCount = selected?.size,
                movableIndex = selected?.singleOrNull()?.let { id -> pages.indexOfFirst { it.id == id } },
                onMoveTo = { index ->
                    selected?.singleOrNull()?.let { onMove(it, index) }
                    scope.launch { if (!grid.showsWhole(index)) grid.scrollToItem(index) }
                },
                onLeave = leave,
                onSelect = { selection = ArrayList() },
                onDelete = {
                    val ids = selected.orEmpty()
                    selection = null
                    onDelete(ids)
                }
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                PageCells(
                    pages = pages,
                    activeId = activeId,
                    selected = selected,
                    grid = grid,
                    onOpen = onOpen,
                    onToggle = { id ->
                        selection = selection?.let { ids -> ArrayList(if (id in ids) ids - id else ids + id) }
                    },
                    onMove = onMove
                )
                Box(Modifier.align(Alignment.BottomCenter)) { snackbarHost() }
            }
        }
    }
}

/** Whether the place [index] is completely on screen. */
private fun LazyGridState.showsWhole(index: Int): Boolean = layoutInfo.visibleItemsInfo.any {
    it.index == index && it.offset.y >= layoutInfo.viewportStartOffset &&
        it.offset.y + it.size.height <= layoutInfo.viewportEndOffset
}

/** [selectedCount] null = not selecting; [movableIndex] is the place of the only selected page. */
@Composable
private fun GridHeader(
    pageCount: Int,
    selectedCount: Int?,
    movableIndex: Int?,
    onMoveTo: (index: Int) -> Unit,
    onLeave: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        IconButton(onClick = onLeave, modifier = Modifier.size(48.dp).testTag("scan_grid_close")) {
            Icon(
                Icons.Default.Close,
                contentDescription = if (selectedCount == null) strings.scanCloseGrid() else strings.cancel
            )
        }
        Text(
            text = if (selectedCount == null) "${strings.scanAllPages()} ($pageCount)"
            else strings.scanSelectedCount(selectedCount),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .semantics { if (selectedCount != null) liveRegion = LiveRegionMode.Polite }
        )
        if (selectedCount == null) {
            TextButton(
                onClick = onSelect,
                modifier = Modifier.heightIn(min = 48.dp).testTag("scan_grid_select")
            ) { Text(strings.scanSelectPages()) }
        } else {
            if (movableIndex != null) {
                // Earlier is towards the start: the arrows mirror with the text direction.
                IconButton(
                    enabled = movableIndex > 0,
                    onClick = { onMoveTo(movableIndex - 1) },
                    modifier = Modifier.size(48.dp).testTag("scan_grid_move_earlier")
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.scanMoveEarlier()) }
                IconButton(
                    enabled = movableIndex < pageCount - 1,
                    onClick = { onMoveTo(movableIndex + 1) },
                    modifier = Modifier.size(48.dp).testTag("scan_grid_move_later")
                ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = strings.scanMoveLater()) }
            }
            IconButton(
                enabled = selectedCount > 0,
                onClick = onDelete,
                modifier = Modifier.size(48.dp).testTag("scan_grid_delete")
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = strings.delete,
                    tint = MaterialTheme.colorScheme.error.copy(alpha = if (selectedCount > 0) 1f else 0.38f)
                )
            }
        }
    }
}

/**
 * The page being dragged. Positions are those of [LazyGridState.layoutInfo]: they count from the
 * left in every language, like the finger's, so nothing here depends on the text direction.
 */
private class GridDrag(private val grid: LazyGridState, private val edgeZone: Float) {
    var id by mutableStateOf<String?>(null)
        private set

    /** The place the page would take if it were dropped now. */
    var target by mutableIntStateOf(0)
        private set
    var from = 0
        private set
    private var finger by mutableStateOf(Offset.Zero)
    private var moved by mutableStateOf(false)
    private var start = Offset.Zero
    private var grab = Offset.Zero

    /** Lifts the page under [at], if there is one. */
    fun start(at: Offset): Boolean {
        val point = at.inLayout()
        val cell = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                point.y >= it.offset.y && point.y < it.offset.y + it.size.height
        } ?: return false
        start = point
        finger = point
        grab = point - cell.offset.toOffset()
        moved = false
        from = cell.index
        target = cell.index
        id = cell.key as String
        return true
    }

    fun moveTo(at: Offset, touchSlop: Float) {
        finger = at.inLayout()
        if ((finger - start).getDistance() > touchSlop) moved = true
        retarget()
    }

    fun stop() {
        id = null
    }

    /** The cell whose middle is nearest to the finger; so also between cells and after the last. */
    fun retarget() {
        if (!moved) return
        val nearest = grid.layoutInfo.visibleItemsInfo.minByOrNull {
            val middle = it.offset.toOffset() + Offset(it.size.width / 2f, it.size.height / 2f)
            (middle - finger).getDistanceSquared()
        }?.index ?: return
        if (nearest == target) return
        // The grid would otherwise follow its first visible page to that page's new place.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        target = nearest
    }

    /** How far the lifted page is from its place in the grid. */
    fun shift(): Offset {
        val cell = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return Offset.Zero
        return finger - grab - cell.offset.toOffset()
    }

    /** -1..1: how fast to scroll (up is negative) because the finger is near an edge. */
    fun edgeSpeed(): Float {
        if (id == null || !moved) return 0f
        val info = grid.layoutInfo
        val above = info.viewportStartOffset + edgeZone - finger.y
        val below = finger.y - (info.viewportEndOffset - edgeZone)
        return when {
            above > 0f -> -(above / edgeZone).coerceAtMost(1f)
            below > 0f -> (below / edgeZone).coerceAtMost(1f)
            else -> 0f
        }
    }

    private fun Offset.inLayout() = Offset(x, y + grid.layoutInfo.viewportStartOffset)
}

@Composable
private fun PageCells(
    pages: List<ScannedPageItem>,
    activeId: String?,
    selected: Set<String>?,
    grid: LazyGridState,
    onOpen: (String) -> Unit,
    onToggle: (String) -> Unit,
    onMove: (String, Int) -> Unit
) {
    val strings = LocalAppStrings.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val move by rememberUpdatedState(onMove)
    val drag = remember(grid, density) { GridDrag(grid, with(density) { EDGE_ZONE.toPx() }) }
    val draggedId = drag.id
    // Only the display changes during a drag: a page added or deleted meanwhile is respected.
    val shownPages = if (draggedId == null) pages else remember(pages, draggedId, drag.target) {
        pages.movePage(draggedId, drag.target)
    }

    val direction by remember(drag) { derivedStateOf { drag.edgeSpeed().compareTo(0f) } }
    LaunchedEffect(drag, direction) {
        if (direction == 0) return@LaunchedEffect
        val perSecond = with(density) { EDGE_SCROLL_PER_SECOND.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val step = drag.edgeSpeed() * perSecond * (now - last) / 1_000_000_000f
            last = now
            if (step != 0f && grid.scrollBy(step) == 0f) break // the first or last page is reached
            drag.retarget()
        }
    }

    val dragging = if (selected != null) Modifier else Modifier.pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Null when the finger was lifted or began to scroll before.
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!drag.start(press.position)) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                while (true) {
                    // The initial pass: before the cells (a tap) and the grid (a scroll) see it.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == press.id } ?: break
                    val cancelled = change.isConsumed
                    event.changes.forEach { it.consume() }
                    if (cancelled) break
                    if (change.pressed) {
                        drag.moveTo(change.position, viewConfiguration.touchSlop)
                    } else {
                        drag.id?.let { id -> if (drag.target != drag.from) move(id, drag.target) }
                        break
                    }
                }
            } finally {
                drag.stop()
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        state = grid,
        // The bottom is free for the snackbar. No padding at the sides here: see GridDrag.
        contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .testTag("scan_grid")
            .then(dragging)
    ) {
        itemsIndexed(shownPages, key = { _, page -> page.id }) { index, page ->
            val lifted = page.id == draggedId
            val active = page.id == activeId
            val checked = selected?.contains(page.id)
            // While selecting, the open page must not look selected.
            val highlighted = checked ?: active
            val actions = if (selected != null) emptyList() else buildList {
                if (index > 0) add(CustomAccessibilityAction(strings.scanMoveEarlier()) {
                    onMove(page.id, index - 1)
                    true
                })
                if (index < shownPages.lastIndex) add(CustomAccessibilityAction(strings.scanMoveLater()) {
                    onMove(page.id, index + 1)
                    true
                })
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    width = if (highlighted) 2.5.dp else 1.dp,
                    color = if (highlighted) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .then(if (lifted) Modifier.zIndex(1f) else Modifier.animateItem())
                    .graphicsLayer {
                        if (lifted) {
                            val shift = drag.shift()
                            translationX = shift.x
                            translationY = shift.y
                            scaleX = 1.05f
                            scaleY = 1.05f
                            shadowElevation = 8.dp.toPx()
                            shape = RoundedCornerShape(12.dp)
                        }
                    }
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag("scan_grid_page_${page.id}")
                    .then(
                        if (checked == null) Modifier
                            .clickable { onOpen(page.id) }
                            .semantics {
                                this.selected = active
                                customActions = actions
                            }
                        else Modifier.toggleable(checked, role = Role.Checkbox) { onToggle(page.id) }
                    )
            ) {
                Box {
                    NumberedThumbnail(page, index + 1, Modifier.fillMaxSize())
                    if (checked != null) SelectionMark(checked, Modifier.align(Alignment.TopStart))
                }
            }
        }
    }
}

@Composable
private fun SelectionMark(checked: Boolean, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, modifier = modifier.padding(4.dp)) {
        Icon(
            imageVector = if (checked) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null, // the cell itself is the checkbox
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
    }
}

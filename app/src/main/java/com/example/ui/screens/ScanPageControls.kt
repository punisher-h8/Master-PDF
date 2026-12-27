package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The controls for many pages that both scanner screens show.

/** What the last "apply to all" changed, kept while its Undo is offered. */
private class LookUndo(val applied: ScanLook, val before: Map<String, ScanLook>, val defaults: ScanLook?)

/** Strings and numbers only: a look is three of them, a page its id and a look. */
private val LookUndoSaver = Saver<LookUndo?, ArrayList<Any>>(
    save = { undo ->
        undo?.let {
            val saved = ArrayList<Any>()
            fun add(look: ScanLook) {
                saved.add(look.filterMode.name)
                saved.add(look.intensity)
                saved.add(look.sharpen)
            }
            add(it.applied)
            saved.add(it.defaults != null)
            it.defaults?.let(::add)
            for ((id, look) in it.before) {
                saved.add(id)
                add(look)
            }
            saved
        }
    },
    restore = { saved ->
        var next = 0
        fun look() = ScanLook(
            ScanFilterMode.valueOf(saved[next++] as String), saved[next++] as Int, saved[next++] as Int
        )
        val applied = look()
        val defaults = if (saved[next++] as Boolean) look() else null
        val before = LinkedHashMap<String, ScanLook>()
        while (next < saved.size) {
            val id = saved[next++] as String
            before[id] = look()
        }
        LookUndo(applied, before, defaults)
    }
)

/** See [rememberApplyToAll]. */
internal class ApplyToAll(val snackbar: SnackbarHostState, val apply: (sourceId: String) -> Unit)

/**
 * "Apply to all pages" with its Undo snackbar, which the screen shows with [ApplyToAll.snackbar].
 * A screen whose new pages take their look from saved defaults passes [defaults] and
 * [onDefaults]: the applied look becomes the default, and Undo takes that back too.
 */
@Composable
internal fun rememberApplyToAll(
    pages: () -> List<ScannedPageItem>,
    onPages: (List<ScannedPageItem>) -> Unit,
    defaults: (() -> ScanLook)? = null,
    onDefaults: (ScanLook) -> Unit = {}
): ApplyToAll {
    val strings = LocalAppStrings.current
    val currentPages by rememberUpdatedState(pages)
    val setPages by rememberUpdatedState(onPages)
    val currentDefaults by rememberUpdatedState(defaults)
    val setDefaults by rememberUpdatedState(onDefaults)
    val snackbar = remember { SnackbarHostState() }
    var pending by rememberSaveable(stateSaver = LookUndoSaver) { mutableStateOf<LookUndo?>(null) }

    LaunchedEffect(pending) {
        val undo = pending ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(
            message = strings.scanAppliedToAll(),
            actionLabel = strings.undoAction,
            duration = SnackbarDuration.Long
        )
        // Already the main thread in the app; for tests, see rememberPhotoImporter.
        withContext(Dispatchers.Main.immediate) {
            if (result == SnackbarResult.ActionPerformed) {
                setPages(currentPages().undoApplyLook(undo.applied, undo.before))
                if (undo.defaults != null && currentDefaults?.invoke() == undo.applied) setDefaults(undo.defaults)
            }
            pending = null
        }
    }

    val apply = remember {
        { sourceId: String ->
            val before = currentPages()
            before.firstOrNull { it.id == sourceId }?.look?.let { look ->
                pending = LookUndo(look, before.looksById(), currentDefaults?.invoke())
                setPages(before.applyLookToAll(sourceId))
                setDefaults(look)
            }
            Unit
        }
    }
    return ApplyToAll(snackbar, apply)
}

/** Shown under the look controls with two pages or more. */
@Composable
internal fun ApplyToAllButton(pages: List<ScannedPageItem>, open: ScannedPageItem, onClick: () -> Unit) {
    if (pages.size < 2) return
    OutlinedButton(
        enabled = pages.any { it.look != open.look },
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("scan_apply_all")
    ) { Text(LocalAppStrings.current.scanApplyToAll()) }
}

/** The line under an open page whose edges were not found, with the way to crop it. */
@Composable
internal fun CropReviewHint(onCrop: () -> Unit) {
    val strings = LocalAppStrings.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().testTag("scan_crop_review")
    ) {
        Text(
            text = strings.scanCropReview(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onCrop,
            modifier = Modifier.heightIn(min = 48.dp).testTag("scan_crop_review_button")
        ) { Text(strings.scanCropBtn()) }
    }
}

/** The same mark on a thumbnail. */
@Composable
internal fun CropReviewBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = modifier.padding(4.dp).testTag("scan_crop_badge")
    ) {
        Icon(
            imageVector = Icons.Default.PriorityHigh,
            contentDescription = LocalAppStrings.current.scanCropReview(),
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(2.dp).size(14.dp)
        )
    }
}

package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.i18n.LocalAppStrings

/**
 * The same page (uri, rotation, crop) with no filter and no sharpening: what the compare button
 * shows while it is held. Only the look differs, so the page geometry is never another page's.
 */
internal fun ScannedPageItem.asOriginalForCompare(): ScannedPageItem = copy(
    filterMode = ScanFilterMode.ORIGINAL,
    filterIntensityPercent = 100,
    sharpenPercent = 0
)

/** The item the preview must draw: the original look while the compare button is held. */
internal fun ScannedPageItem.forCompare(held: Boolean): ScannedPageItem =
    if (held) asOriginalForCompare() else this

/**
 * Hold-to-compare button. The state lives with the caller ([held], scoped to the page there), so a
 * page change or delete resets the highlight and the TalkBack toggle with it. A hold calls
 * [onHoldChange] true, a release or cancel false. It consumes its own pointer events so the
 * scrolling parent never takes the gesture, and it releases when it leaves composition or the
 * screen stops. TalkBack gets a button role, a state description, a click and a custom action that toggle.
 */
@Composable
fun CompareHoldButton(held: Boolean, onHoldChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalAppStrings.current
    val latest by rememberUpdatedState(onHoldChange)
    val latestHeld by rememberUpdatedState(held)

    DisposableEffect(Unit) {
        onDispose { latest(false) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) latest(false)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val description = strings.scanCompareHold
    val toggleLabel = strings.scanCompareToggleAction
    val stateText = if (held) strings.scanCompareStateOriginal else strings.scanCompareStateProcessed
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(
                if (held) MaterialTheme.colorScheme.primaryContainer
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .semantics {
                role = Role.Button
                contentDescription = description
                stateDescription = stateText
                onClick(label = toggleLabel) {
                    latest(!latestHeld)
                    true
                }
                customActions = listOf(
                    CustomAccessibilityAction(toggleLabel) {
                        latest(!latestHeld)
                        true
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    latest(true)
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        latest(false)
                    }
                }
            }
    ) {
        Icon(
            imageVector = Icons.Default.Compare,
            contentDescription = null,
            tint = if (held) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The corner badge shown while the original is displayed. */
@Composable
fun CompareOriginalBadge(modifier: Modifier = Modifier) {
    val strings = LocalAppStrings.current
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.padding(8.dp).semantics(mergeDescendants = true) {}.testTag("compare_original_label")
    ) {
        Text(
            text = strings.scanCompareOriginal,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * The text-sharpness slider does nothing only on a pure black-and-white page (filter Black and
 * White at 100 % intensity); below that the original is blended back in and sharpening shows.
 */
internal fun scanSharpenEnabled(filterMode: com.example.data.ScanFilterMode, intensityPercent: Int): Boolean =
    filterMode != com.example.data.ScanFilterMode.BLACK_WHITE || intensityPercent < 100

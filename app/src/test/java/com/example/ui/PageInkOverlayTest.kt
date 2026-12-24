package com.example.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.example.data.InkStroke
import com.example.ui.screens.InkToolPreset
import com.example.ui.screens.PageInkOverlay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageInkOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun strokesDrawnOneAfterTheOther_areAllKept() {
        var saved by mutableStateOf<List<InkStroke>>(emptyList())
        compose.setContent {
            // Like the reader: the callback adds to the strokes of the composition it was made in.
            val strokes = saved
            PageInkOverlay(
                strokes = strokes,
                isDrawingEnabled = true,
                activeTool = InkToolPreset.entries.first(),
                onStrokeCompleted = { saved = strokes + it },
                modifier = Modifier.size(200.dp).testTag("page")
            )
        }
        for (y in listOf(20f, 60f, 100f)) {
            compose.onNodeWithTag("page").performTouchInput { swipe(Offset(10f, y), Offset(150f, y), 200) }
            compose.waitForIdle()
        }
        assertEquals(3, saved.size)
    }
}

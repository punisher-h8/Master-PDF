package com.example.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import com.example.data.CropPoint
import com.example.data.CropQuad
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.screens.CompareHoldButton
import com.example.ui.screens.CompareOriginalBadge
import com.example.ui.screens.PreviewContent
import com.example.ui.screens.PreviewKey
import com.example.ui.screens.asOriginalForCompare
import com.example.ui.screens.forCompare
import com.example.ui.screens.previewContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanCompareTest {
    @get:Rule
    val compose = createComposeRule()

    private val crop = CropQuad(CropPoint(0.1f, 0.1f), CropPoint(0.9f, 0.1f), CropPoint(0.9f, 0.9f), CropPoint(0.1f, 0.9f))
    private fun item(id: String = "p1") = ScannedPageItem(
        id = id, uri = Uri.parse("content://x/$id"), rotationDegrees = 90,
        filterMode = ScanFilterMode.NATURAL, filterIntensityPercent = 60, sharpenPercent = 40, crop = crop
    )

    @Test
    fun asOriginalForCompare_keepsPageGeometry_andNeutralisesTheLook() {
        val o = item().asOriginalForCompare()
        assertEquals(item().uri, o.uri)
        assertEquals(item().id, o.id)
        assertEquals(90, o.rotationDegrees)
        assertEquals(crop, o.crop)
        assertEquals(ScanFilterMode.ORIGINAL, o.filterMode)
        assertEquals(100, o.filterIntensityPercent)
        assertEquals(0, o.sharpenPercent)
    }

    @Test
    fun forCompare_onlyChangesTheItemWhileHeld() {
        val i = item()
        assertSame(i, i.forCompare(false))
        assertEquals(ScanFilterMode.ORIGINAL, i.forCompare(true).filterMode)
    }

    @Test
    fun theHeldLookNeverReusesAProcessedBitmap() {
        // The compare slot is separate from the processed one: with nothing rendered for the
        // original yet, an uncropped page shows the raw photo and a cropped one progress,
        // never the processed bitmap of the same page.
        val i = item()
        val processedKey = PreviewKey("u", 90, i.filterMode, 60, 40, crop)
        val originalKey = PreviewKey("u", 90, ScanFilterMode.ORIGINAL, 100, 0, crop)
        assertEquals(PreviewContent.PROGRESS, previewContent(null, originalKey, null))
        assertEquals(PreviewContent.PHOTO, previewContent(null, originalKey.copy(crop = null), null))
        // A bitmap of another page or rotation is not shown either.
        assertEquals(PreviewContent.PROGRESS, previewContent(originalKey.copy(uriString = "v"), originalKey, null))
        assertEquals(PreviewContent.PROGRESS, previewContent(originalKey.copy(rotationDegrees = 0), originalKey, null))
        // The processed key differs from the original one only by its look.
        assertNotEquals(processedKey, originalKey)
        assertTrue(processedKey.samePage(originalKey))
    }

    @Test
    fun holdingShowsTheOriginalLabel_andReleasingRemovesIt() {
        var held by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides ArabicStrings) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                    CompareHoldButton(held = held, onHoldChange = { held = it }, modifier = Modifier.testTag("cmp"))
                    if (held) CompareOriginalBadge()
                }
            }
        }
        compose.onNodeWithTag("compare_original_label").assertDoesNotExist()
        compose.onNodeWithTag("cmp").performTouchInput { down(center) }
        compose.waitForIdle()
        compose.onNodeWithTag("compare_original_label").assertTextEquals("الأصلي")
        compose.onNodeWithTag("cmp").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("compare_original_label").assertDoesNotExist()
        assertFalse(held)
    }

    @Test
    fun theButtonIsDisplayed_andAtLeast48dp_withTheDescription() {
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                CompareHoldButton(held = false, onHoldChange = {}, modifier = Modifier.testTag("cmp"))
            }
        }
        compose.onNodeWithTag("cmp").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Hold to show the original")
        assertEquals("Hold to show the original", EnglishStrings.scanCompareHold)
        assertEquals("اضغط مطولًا لعرض الأصلي", ArabicStrings.scanCompareHold)
    }

    @Test
    fun leavingCompositionWhileHeld_releases() {
        var held by mutableStateOf(false)
        var show by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides ArabicStrings) {
                if (show) CompareHoldButton(held = held, onHoldChange = { held = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        compose.onNodeWithTag("cmp").performTouchInput { down(center) }
        compose.waitForIdle()
        assertTrue(held)
        show = false
        compose.waitForIdle()
        assertFalse(held)
    }

    @Test
    fun aPageChangeWhileHeld_returnsToNormal_andAnewPressWorks() {
        // The screens scope the hold state with remember(page.id): a new page starts released,
        // and the long-lived button must write to the NEW state, not the old one.
        var pageId by mutableStateOf("a")
        val heldByPage = mutableMapOf<String, Boolean>()
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides ArabicStrings) {
                var held by androidx.compose.runtime.remember(pageId) { mutableStateOf(false) }
                heldByPage[pageId] = held
                CompareHoldButton(held = held, onHoldChange = { held = it; heldByPage[pageId] = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        compose.onNodeWithTag("cmp").performTouchInput { down(center) }
        compose.waitForIdle()
        assertEquals(true, heldByPage["a"])
        pageId = "b"
        compose.waitForIdle()
        assertEquals(false, heldByPage["b"])
        compose.onNodeWithTag("cmp").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("cmp").performTouchInput { down(center) }
        compose.waitForIdle()
        assertEquals(true, heldByPage["b"])
        compose.onNodeWithTag("cmp").performTouchInput { up() }
    }

    @Test
    fun theTalkBackActionToggles() {
        var held by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                CompareHoldButton(held = held, onHoldChange = { held = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        val node = compose.onNodeWithTag("cmp")
        compose.runOnUiThread { node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertTrue(held)
        compose.runOnUiThread { node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertFalse(held)
    }

    @Test
    fun toggledOn_thenPageChange_isNotToggled_andOneActivationTurnsItOn() {
        var pageId by mutableStateOf("a")
        var heldNow = false
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                var held by androidx.compose.runtime.remember(pageId) { mutableStateOf(false) }
                heldNow = held
                CompareHoldButton(held = held, onHoldChange = { held = it; heldNow = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        val node = compose.onNodeWithTag("cmp")
        compose.runOnUiThread { node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertTrue(heldNow)
        pageId = "b"
        compose.waitForIdle()
        assertFalse(heldNow)
        compose.onNodeWithTag("cmp").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Showing the processed page"))
        compose.runOnUiThread { node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first().action() }
        compose.waitForIdle()
        assertTrue(heldNow)
        compose.onNodeWithTag("cmp").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Showing the original"))
    }

    @Test
    fun theButtonIsAButton_andClickToggles() {
        var held by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalAppStrings provides ArabicStrings) {
                CompareHoldButton(held = held, onHoldChange = { held = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        compose.onNodeWithTag("cmp").assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button
            )
        )
        compose.runOnUiThread {
            compose.onNodeWithTag("cmp").fetchSemanticsNode().config[SemanticsActions.OnClick].action?.invoke()
        }
        compose.waitForIdle()
        assertTrue(held)
    }

    @Test
    fun theActivityStopping_whileHeld_releases() {
        var held by mutableStateOf(false)
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this)
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        owner.registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        compose.setContent {
            CompositionLocalProvider(
                LocalAppStrings provides ArabicStrings,
                androidx.compose.ui.platform.LocalLifecycleOwner provides owner
            ) {
                CompareHoldButton(held = held, onHoldChange = { held = it }, modifier = Modifier.testTag("cmp"))
            }
        }
        compose.onNodeWithTag("cmp").performTouchInput { down(center) }
        compose.waitForIdle()
        assertTrue(held)
        compose.runOnUiThread { owner.registry.currentState = androidx.lifecycle.Lifecycle.State.CREATED }
        compose.waitForIdle()
        assertFalse(held)
    }
}

package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.View.MeasureSpec
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.data.ScannedPageItem
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.screens.ScanPagesGrid
import com.example.ui.screens.cachedThumbnail
import com.example.ui.screens.deletePages
import com.example.ui.screens.movePage
import com.example.ui.screens.previewKey
import com.example.ui.screens.resetPreviewQueueForTests
import com.example.ui.theme.MasterPdfTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream

/** The grid of all pages: alone, and as both scanner screens use it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp", shadows = [ShadowNoDocumentScanner::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanPagesGridTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tester by lazy { StateRestorationTester(compose) }

    private var pages by mutableStateOf(emptyList<ScannedPageItem>())
    private val opened = mutableListOf<String>()
    private val moves = mutableListOf<Pair<String, Int>>()
    private val deletes = mutableListOf<Set<String>>()
    private var closed = 0

    @Before
    fun freshQueues() = resetPreviewQueueForTests()

    private fun photos(count: Int): List<Uri> = List(count) { i ->
        val file = File(context.cacheDir, "grid_$i.png")
        val bmp = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x333334) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Uri.fromFile(file)
    }

    private fun showGrid(count: Int, language: AppLanguage = AppLanguage.EN, review: Set<String> = emptySet()) {
        pages = photos(count).mapIndexed { i, uri -> ScannedPageItem("p$i", uri, cropNeedsReview = "p$i" in review) }
        tester.setContent {
            // Arabic also lays out from right to left.
            MasterPdfTheme(settings = AppearanceSettings(language = language)) {
                ScanPagesGrid(
                    pages = pages,
                    activeId = "p0",
                    onOpen = { opened += it },
                    onMove = { id, to -> moves += id to to; pages = pages.movePage(id, to) },
                    onDelete = { deletes += it; pages = pages.deletePages(it) },
                    onClose = { closed++ }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun order() = pages.map { it.id }
    private fun cell(id: String) = compose.onNodeWithTag("scan_grid_page_$id")
    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(10_000) { condition() }

    /** The middle of a cell in the coordinates of the grid. */
    private fun middleOf(id: String): Offset =
        cell(id).fetchSemanticsNode().boundsInRoot.center -
            compose.onNodeWithTag("scan_grid").fetchSemanticsNode().boundsInRoot.topLeft

    private fun press(at: Offset) = compose.onNodeWithTag("scan_grid").performTouchInput {
        down(at)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        move()
    }

    private fun dragTo(at: Offset) {
        compose.onNodeWithTag("scan_grid").performTouchInput { moveTo(at) }
        compose.waitForIdle()
    }

    private fun release() {
        compose.onNodeWithTag("scan_grid").performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun drag(from: String, to: Offset) {
        press(middleOf(from))
        dragTo(to)
        release()
    }

    // ---- the grid ----

    @Test
    fun showsEveryPageWithItsNumber_andTappingOpensIt() {
        showGrid(5, review = setOf("p1"))
        assertTrue(shows("${EnglishStrings.scanAllPages()} (5)"))
        for (i in 0..4) cell("p$i").assertIsDisplayed()
        for (i in 1..5) compose.onAllNodesWithText("$i", useUnmergedTree = true).assertCountEquals(1)
        assertEquals("the review mark", 1, count("scan_crop_badge"))
        cell("p3").performClick()
        assertEquals(listOf("p3"), opened)
    }

    private fun checkDrag(language: AppLanguage) {
        showGrid(6, language)
        val rtl = language == AppLanguage.AR
        assertEquals("the first page is at the start", rtl, middleOf("p0").x > middleOf("p1").x)
        // One place on: the cell it is dropped on makes room.
        drag("p0", middleOf("p1"))
        assertEquals(listOf("p1", "p0", "p2", "p3", "p4", "p5"), order())
        // Back to the first place, then down a row.
        drag("p0", middleOf("p1"))
        assertEquals(listOf("p0", "p1", "p2", "p3", "p4", "p5"), order())
        drag("p1", middleOf("p5"))
        assertEquals(listOf("p0", "p2", "p3", "p4", "p5", "p1"), order())
        assertEquals("only a drop is reported", listOf("p0" to 1, "p0" to 0, "p1" to 5), moves)
        assertTrue("a drag opens nothing", opened.isEmpty())
    }

    @Test
    fun longPressAndDrag_movesThePage() = checkDrag(AppLanguage.EN)

    @Test
    fun longPressAndDrag_movesThePage_rightToLeft() = checkDrag(AppLanguage.AR)

    @Test
    fun draggingBelowTheLastPage_putsItLast() {
        showGrid(5)
        val lastRow = middleOf("p4")
        drag("p0", Offset(middleOf("p2").x, lastRow.y))
        assertEquals(listOf("p1", "p2", "p3", "p4", "p0"), order())
    }

    @Test
    fun aLongPressWithoutADrag_changesAndOpensNothing() {
        showGrid(5)
        press(middleOf("p3"))
        release()
        assertTrue(moves.isEmpty() && opened.isEmpty())
        cell("p3").performClick()
        assertEquals(listOf("p3"), opened)
    }

    @Test
    fun aQuickSwipe_scrollsAndMovesNothing() {
        showGrid(30)
        val at = middleOf("p3")
        compose.onNodeWithTag("scan_grid").performTouchInput {
            down(at)
            repeat(10) { moveBy(Offset(0f, -30f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue(moves.isEmpty() && opened.isEmpty())
        assertEquals("scrolled away", 0, count("scan_grid_page_p0"))
    }

    @Test
    fun holdingAtTheBottomEdge_scrollsToTheEnd_andBack() {
        showGrid(30)
        val height = compose.onNodeWithTag("scan_grid").fetchSemanticsNode().size.height
        press(middleOf("p0"))
        dragTo(Offset(middleOf("p2").x, height - 2f))
        cell("p29").assertIsDisplayed()
        cell("p0").assertIsDisplayed()
        release()
        assertEquals("p0", order().last())
        assertEquals((1..29).map { "p$it" }, order().dropLast(1))

        press(middleOf("p0"))
        dragTo(Offset(middleOf("p0").x, 2f))
        cell("p1").assertIsDisplayed()
        release()
        assertTrue("near the top again", order().indexOf("p0") < 3)
        assertEquals((1..29).map { "p$it" }, order() - "p0")
    }

    @Test
    fun aPageAddedDuringADrag_isKept_andADeletedOneDoesNotComeBack() {
        showGrid(4)
        press(middleOf("p0"))
        dragTo(middleOf("p1"))
        compose.runOnUiThread { pages = pages + ScannedPageItem("new", pages[0].uri) }
        compose.waitForIdle()
        release()
        assertEquals(listOf("p1", "p0", "p2", "p3", "new"), order())
        press(middleOf("p0"))
        dragTo(middleOf("p2"))
        compose.runOnUiThread { pages = pages.deletePages(setOf("p0")) }
        compose.waitForIdle()
        release()
        assertEquals(listOf("p1", "p2", "p3", "new"), order())
    }

    private fun actionsOf(id: String) =
        cell(id).fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }

    private fun runAction(id: String, label: String) {
        compose.runOnUiThread { actionsOf(id).single { it.label == label }.action() }
        compose.waitForIdle()
    }

    @Test
    fun talkBackActions_moveThePageOnePlace() {
        showGrid(3)
        val earlier = EnglishStrings.scanMoveEarlier()
        val later = EnglishStrings.scanMoveLater()
        assertEquals(listOf(later), actionsOf("p0").map { it.label })
        assertEquals(listOf(earlier, later), actionsOf("p1").map { it.label })
        assertEquals(listOf(earlier), actionsOf("p2").map { it.label })
        runAction("p0", later)
        assertEquals(listOf("p1", "p0", "p2"), order())
        runAction("p2", earlier)
        assertEquals(listOf("p1", "p2", "p0"), order())
    }

    @Test
    fun selecting_showsTheCount_survivesRecreation_andDeletes() {
        showGrid(5)
        compose.onNodeWithTag("scan_grid_select").performClick()
        compose.onNodeWithTag("scan_grid_delete").assertIsNotEnabled()
        cell("p1").performClick()
        cell("p3").performClick()
        cell("p4").performClick()
        cell("p4").assertIsOn().performClick()
        assertTrue(opened.isEmpty())
        assertTrue(shows(EnglishStrings.scanSelectedCount(2)))

        tester.emulateSavedInstanceStateRestore()
        assertTrue(shows(EnglishStrings.scanSelectedCount(2)))
        cell("p1").assertIsOn()
        cell("p2").assertIsOff()
        // No drag while selecting.
        drag("p0", middleOf("p2"))
        assertTrue(moves.isEmpty())

        compose.onNodeWithTag("scan_grid_delete").performClick()
        compose.waitForIdle()
        assertEquals(listOf(setOf("p1", "p3")), deletes)
        assertTrue("selecting is over", shows("${EnglishStrings.scanAllPages()} (3)"))
        assertEquals(0, closed)
    }

    private fun checkMoveButtons(language: AppLanguage) {
        showGrid(4, language)
        val strings = if (language == AppLanguage.AR) ArabicStrings else EnglishStrings
        val earlier = compose.onNodeWithTag("scan_grid_move_earlier")
        val later = compose.onNodeWithTag("scan_grid_move_later")
        compose.onNodeWithTag("scan_grid_select").performClick()
        earlier.assertDoesNotExist()
        cell("p1").performClick()
        earlier.assertContentDescriptionEquals(strings.scanMoveEarlier())
        later.assertContentDescriptionEquals(strings.scanMoveLater())
        assertEquals(
            "earlier is on the side the pages start from", middleOf("p0").x < middleOf("p1").x,
            earlier.fetchSemanticsNode().boundsInRoot.center.x < later.fetchSemanticsNode().boundsInRoot.center.x
        )
        earlier.performClick()
        assertEquals(listOf("p1", "p0", "p2", "p3"), order())
        cell("p1").assertIsOn()
        earlier.assertIsNotEnabled()
        repeat(3) { later.assertIsEnabled().performClick() }
        assertEquals(listOf("p0", "p2", "p3", "p1"), order())
        cell("p1").assertIsOn()
        later.assertIsNotEnabled()
        earlier.assertIsEnabled()
        // Only for exactly one page.
        cell("p2").performClick()
        earlier.assertDoesNotExist()
        later.assertDoesNotExist()
        assertTrue(opened.isEmpty() && deletes.isEmpty())
    }

    @Test
    fun oneSelectedPage_canBeMovedWithButtons() = checkMoveButtons(AppLanguage.EN)

    @Test
    fun oneSelectedPage_canBeMovedWithButtons_rightToLeft() = checkMoveButtons(AppLanguage.AR)

    @Test
    fun aPageMovedWithTheButtons_staysInSight() {
        showGrid(30)
        compose.onNodeWithTag("scan_grid_select").performClick()
        cell("p0").performClick()
        repeat(29) {
            compose.onNodeWithTag("scan_grid_move_later").performClick()
            cell("p0").assertIsDisplayed()
        }
        assertEquals("p0", order().last())
        repeat(29) {
            compose.onNodeWithTag("scan_grid_move_earlier").performClick()
            cell("p0").assertIsDisplayed()
        }
        assertEquals("p0", order().first())
    }

    @Test
    fun leavingTheSelection_deletesNothing_andCloseCloses() {
        showGrid(3)
        compose.onNodeWithTag("scan_grid_select").performClick()
        cell("p1").performClick()
        compose.onNodeWithTag("scan_grid_close").performClick()
        assertEquals(0, closed)
        compose.onNodeWithTag("scan_grid_select").performClick()
        assertTrue("starts empty", shows(EnglishStrings.scanSelectedCount(0)))
        compose.onNodeWithTag("scan_grid_close").performClick()
        compose.onNodeWithTag("scan_grid_close").performClick()
        assertEquals(1, closed)
        assertTrue(deletes.isEmpty())
    }

    @Test
    fun withoutPages_itClosesItself() {
        showGrid(2)
        compose.onNodeWithTag("scan_grid_select").performClick()
        cell("p0").performClick()
        cell("p1").performClick()
        compose.onNodeWithTag("scan_grid_delete").performClick()
        waitFor { closed == 1 }
    }

    /** See CropPageDialogTest: a window kept between the bars, or lying under them. */
    private fun checkButtonsAreReachable(shorterBy: Int = 0, bars: Insets = Insets.NONE) {
        showGrid(30, AppLanguage.AR)
        val decor = ShadowDialog.getLatestDialog().window!!.decorView
        val height = decor.height - shorterBy
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                decor, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), bars).build()
            )
            decor.measure(
                MeasureSpec.makeMeasureSpec(decor.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            )
            decor.layout(0, 0, decor.width, height)
        }
        fun check(tag: String) {
            val node = compose.onNodeWithTag(tag).assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).fetchSemanticsNode()
            val top = node.positionInRoot.y
            val bottom = top + node.size.height // not clipped, unlike boundsInRoot
            assertTrue("$tag $top..$bottom in a window of $height", top >= bars.top && bottom <= height - bars.bottom)
            assertTrue(tag, node.positionInRoot.x >= 0f && node.positionInRoot.x + node.size.width <= decor.width)
        }
        for (tag in listOf("scan_grid_close", "scan_grid_select", "scan_grid")) check(tag)
        cell("p0").assertWidthIsAtLeast(104.dp)
        compose.onNodeWithTag("scan_grid").performScrollToNode(hasTestTag("scan_grid_page_p29"))
        check("scan_grid_page_p29")
        compose.onNodeWithTag("scan_grid_select").performClick()
        for (tag in listOf("scan_grid_close", "scan_grid_delete")) check(tag)
        assertTrue(shows(ArabicStrings.scanSelectedCount(0)))
        cell("p29").performClick()
        for (tag in listOf("scan_grid_close", "scan_grid_move_earlier", "scan_grid_move_later", "scan_grid_delete")) check(tag)
        compose.onNodeWithText(ArabicStrings.scanSelectedCount(1)).assertIsDisplayed()
    }

    @Test
    fun buttons_fitAWindowBetweenTheSystemBars() = checkButtonsAreReachable(shorterBy = 80)

    @Test
    fun buttons_stayAboveTheNavigationBar() = checkButtonsAreReachable(bars = Insets.of(0, 32, 0, 48))

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun buttons_fitInLandscape() = checkButtonsAreReachable(shorterBy = 72)

    @Test
    fun onlyVisiblePagesAreRendered() {
        showGrid(30)
        waitFor { cachedThumbnail(pages[0].previewKey()) != null && cachedThumbnail(pages[5].previewKey()) != null }
        compose.waitForIdle()
        assertNull(cachedThumbnail(pages[29].previewKey()))
    }

    // ---- both screens ----

    private fun showScreen(count: Int, screen: @Composable () -> Unit) {
        val uris = photos(count)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    if (contract is ActivityResultContracts.PickMultipleVisualMedia) dispatchResult(requestCode, uris)
                }
            }
        }
        tester.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { screen() }
            }
        }
    }

    @Composable
    private fun Scanner() = DocumentScannerScreen(
        isBusy = false, showBackButton = false, onBack = {}, onCompileScan = { _, _, _ -> },
        onSaveImagesToGallery = { _, _, _ -> }, onShareScan = { _, _, _, _, _ -> }
    )

    @Composable
    private fun Camera() = QuickCameraScreen(
        isBusy = false, onCompileCapture = { _, _, _ -> }, onSaveImagesToGallery = { _, _, _ -> },
        onShareScan = { _, _, _, _, _ -> }, onOpenScannerTab = {}
    )

    private fun scrollTo(tag: String) =
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(tag))

    private fun openGrid() {
        scrollTo("scan_all_pages")
        compose.onNodeWithTag("scan_all_pages").assertHeightIsAtLeast(48.dp).performClick()
        waitFor { count("scan_grid") == 1 }
    }

    /** The cell of the page that is number [n] now: its tag holds an id the test does not know. */
    private fun clickCell(n: Int) =
        compose.onAllNodes(hasContentDescription("${EnglishStrings.onPageLabel} $n") and gridCell)
            .onFirst().performClick()

    private val gridCell = SemanticsMatcher("is a cell of the grid") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("scan_grid_page_") == true
    }

    private fun label(n: Int, of: Int) = "${EnglishStrings.onPageLabel} $n / $of"
    private fun waitForPage(n: Int, of: Int, cardTag: String) {
        waitFor { runCatching { scrollTo(cardTag) }.isSuccess && shows(label(n, of)) }
    }

    private fun checkScreen(galleryTag: String, cardTag: String, deleteTag: String, screen: @Composable () -> Unit) {
        showScreen(4, screen)
        compose.onNodeWithTag(galleryTag).performClick()
        waitForPage(4, 4, cardTag)

        openGrid()
        clickCell(2)
        waitFor { count("scan_grid") == 0 }
        waitForPage(2, 4, cardTag)

        // Deleting pages 1 and 3 keeps page 2 open, now as the first; the undo survives a turn.
        openGrid()
        compose.onNodeWithTag("scan_grid_select").performClick()
        clickCell(1)
        clickCell(3)
        compose.onNodeWithTag("scan_grid_delete").performClick()
        waitFor { shows(EnglishStrings.scanPagesDeleted(2)) }
        tester.emulateSavedInstanceStateRestore()
        waitFor { count("scan_grid") == 1 && shows(EnglishStrings.undoAction) }
        compose.onNodeWithTag("scan_grid_close").performClick()
        waitForPage(1, 2, cardTag)
        waitFor { shows(EnglishStrings.undoAction) }
        compose.onNodeWithText(EnglishStrings.undoAction).performClick()
        waitForPage(2, 4, cardTag)

        // Deleting all closes the grid; the undo is then on the screen, and the grid stays closed.
        openGrid()
        compose.onNodeWithTag("scan_grid_select").performClick()
        for (n in 1..4) clickCell(n)
        compose.onNodeWithTag("scan_grid_delete").performClick()
        waitFor { count("scan_grid") == 0 && shows(EnglishStrings.undoAction) }
        compose.onNodeWithText(EnglishStrings.undoAction).performClick()
        waitForPage(4, 4, cardTag)
        assertEquals(0, count("scan_grid"))

        // The delete button of the open page: the last page before it opens, with the same undo.
        compose.onNodeWithTag(deleteTag).performClick()
        waitForPage(3, 3, cardTag)
        waitFor { shows(EnglishStrings.scanPagesDeleted(1)) }
    }

    @Test
    fun scanner_gridOpensDeletesAndUndoes() =
        checkScreen("scanner_gallery_button", "scanner_page_card", "scanner_delete_page_button") { Scanner() }

    @Test
    fun camera_gridOpensDeletesAndUndoes() =
        checkScreen("camera_empty_gallery_button", "camera_page_card", "camera_delete_shot_button") { Camera() }

    @Test
    fun scanner_moveButtonsKeepThePageOpen() {
        showScreen(3) { Scanner() }
        compose.onNodeWithTag("scanner_gallery_button").performClick()
        waitForPage(3, 3, "scanner_page_card")
        compose.onNodeWithTag("scanner_move_down_button").assertIsNotEnabled()
        compose.onNodeWithTag("scanner_move_up_button").performClick()
        waitForPage(2, 3, "scanner_page_card")
        compose.onNodeWithTag("scanner_move_down_button").performClick()
        waitForPage(3, 3, "scanner_page_card")
    }

    @Test
    fun onePage_hasNoGridButton() {
        showScreen(1) { Scanner() }
        compose.onNodeWithTag("scanner_gallery_button").performClick()
        waitFor { count("crop_cancel") == 1 }
        compose.onNodeWithTag("crop_cancel").performClick()
        compose.waitForIdle()
        scrollTo("scanner_compile_button")
        assertEquals(0, count("scan_all_pages"))
    }
}

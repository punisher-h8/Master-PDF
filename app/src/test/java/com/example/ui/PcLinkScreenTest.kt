package com.example.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import com.example.data.AppLanguage
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.AppearanceSettings
import com.example.data.PcLink
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.PcLinkContent
import com.example.ui.screens.PcLinkSettingsRow
import com.example.ui.screens.pcLinkDateTime
import com.example.ui.theme.MasterPdfTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.GregorianCalendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcLinkScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val s = EnglishStrings
    private val calls = mutableListOf<String>()
    private val linked = PcLinkUiState(
        linked = true, pcName = "Desk", reachable = true, lastSyncAt = 1_700_000_000_000L, enabled = true
    )

    private fun show(state: PcLinkUiState, language: AppLanguage = AppLanguage.EN) {
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = language, fontScale = 1.35f)) { Content(state) }
        }
    }

    @Composable
    private fun Content(state: PcLinkUiState) = PcLinkContent(
        state = state,
        onBack = { calls += "back" },
        onScan = { calls += "scan" },
        onSyncNow = { calls += "sync" },
        onSetEnabled = { calls += "enabled $it" },
        onSendPrevious = { calls += "previous" },
        onUnlink = { calls += "unlink" },
        onConnect = { calls += "connect $it" }
    )

    private fun text(value: String) = compose.onNodeWithText(value)
    private fun click(value: String) = text(value).performScrollTo().performClick()

    @Test
    fun notLinked_offersTheScan() {
        show(PcLinkUiState())
        text(s.pcLinkTitle).assertIsDisplayed()
        text(s.pcLinkIntro).assertExists()
        text(s.pcLinkWifiOnly).assertExists()
        text(s.pcLinkSyncNow).assertDoesNotExist()
        click(s.pcLinkScan)
        assertEquals(listOf("scan"), calls)
    }

    @Test
    fun linkedAndConnected_showsTheStateAndActions() {
        show(linked.copy(pending = 4, skipped = 2))
        text(s.pcLinkLinkedTo("Desk")).assertExists()
        text(s.pcLinkReachable).assertExists()
        text(s.pcLinkPending(4)).assertExists()
        text(s.pcLinkSkipped(2)).assertExists()
        text(s.pcLinkNeverSynced).assertDoesNotExist()
        text(s.pcLinkScan).assertDoesNotExist()
        text(s.pcLinkRelink).assertDoesNotExist()
        click(s.pcLinkSyncNow)
        click(s.pcLinkSendPrevious)
        click(s.pcLinkEnabled)
        assertEquals(listOf("sync", "previous", "enabled false"), calls)
    }

    @Test
    fun unlinking_asksFirst() {
        show(linked)
        click(s.pcLinkUnlink)
        text(s.pcLinkUnlinkConfirm("Desk")).assertIsDisplayed()
        text(s.cancel).performClick()
        text(s.pcLinkUnlinkConfirm("Desk")).assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)

        click(s.pcLinkUnlink)
        compose.onNodeWithTag("pc_link_unlink_confirm").performClick()
        assertEquals(listOf("unlink"), calls)
    }

    @Test
    fun unreachableAndNeverSynced_saysSo() {
        show(linked.copy(reachable = false, lastSyncAt = null, message = PcLinkMessage.FAILED))
        text(s.pcLinkUnreachable).assertExists()
        text(s.pcLinkReachable).assertDoesNotExist()
        text(s.pcLinkNeverSynced).assertExists()
        text(s.pcLinkFailed).assertExists()
        text(s.pcLinkSkipped(0)).assertDoesNotExist()
    }

    @Test
    fun unreachable_offersTheScanToo_andKeepsTheRest() {
        show(linked.copy(reachable = false))
        text(s.pcLinkRelink).assertDoesNotExist()
        click(s.pcLinkScan)
        click(s.pcLinkSyncNow)
        assertEquals(listOf("scan", "sync"), calls)
    }

    @Test
    fun withoutWifi_saysSoOnce() {
        show(linked.copy(reachable = false, message = PcLinkMessage.WIFI_NEEDED))
        text(s.pcLinkWifiOnly).assertExists() // Fails if it is there twice.
        text(s.pcLinkFailed).assertDoesNotExist()
    }

    @Test
    fun switchedOff_isNotCalledRevoked() {
        show(linked.copy(enabled = false))
        text(s.pcLinkRelink).assertDoesNotExist()
        compose.onNodeWithTag("pc_link_enabled").assertIsOff()
        click(s.pcLinkSyncNow)
        click(s.pcLinkSendPrevious)
        assertEquals(listOf("sync", "previous"), calls)
    }

    @Test
    fun sending_showsADeterminateBarWithTheCount() {
        show(linked.copy(activity = PcLinkActivity.SYNCING, progress = PcLinkProgress(2, 5)))
        text(s.pcLinkProgress(2, 5)).assertExists()
        text(s.pcLinkSyncing).assertDoesNotExist()
        compose.onNodeWithTag("pc_link_progress").assertRangeInfoEquals(ProgressBarRangeInfo(0.4f, 0f..1f))
    }

    @Test
    fun revoked_asksToScanAgain() {
        show(linked.copy(revoked = true))
        text(s.pcLinkRelink).assertExists()
        text(s.pcLinkSyncNow).assertDoesNotExist()
        text(s.pcLinkSendPrevious).assertDoesNotExist()
        text(s.pcLinkReachable).assertDoesNotExist()
        click(s.pcLinkScan)
        assertEquals(listOf("scan"), calls)
    }

    @Test
    fun busy_saysWhat_andDisablesTheButtons() {
        show(linked.copy(activity = PcLinkActivity.SYNCING))
        text(s.pcLinkSyncing).assertExists()
        text(s.pcLinkSyncNow).assertIsNotEnabled()
        text(s.pcLinkSendPrevious).assertIsNotEnabled()
        text(s.pcLinkUnlink).assertIsNotEnabled()
        compose.onNodeWithTag("pc_link_enabled").assertIsEnabled()
    }

    @Test
    fun linking_disablesTheScan() {
        show(PcLinkUiState(activity = PcLinkActivity.LINKING))
        text(s.pcLinkLinking).assertExists()
        text(s.pcLinkScan).assertIsNotEnabled()
    }

    @Test
    fun settingsRow_saysWhetherAPcIsLinked_andOpensTheScreen() {
        val prefs = AppPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        val link = PcLink("Desk", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L)
        runBlocking { prefs.setPcLink(null) }
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                PcLinkSettingsRow(onClick = { calls += "open" })
            }
        }
        fun shows(value: String) = compose.waitUntil(5_000) {
            compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            shows(s.pcLinkNotLinked)
            runBlocking { prefs.setPcLink(link) }
            shows(s.pcLinkLinkedTo("Desk"))
            runBlocking { prefs.setPcRevoked("token") }
            shows(s.pcLinkRelink)
            text(s.pcLinkTitle).performClick()
            assertEquals(listOf("open"), calls)
        } finally {
            runBlocking { prefs.setPcLink(null) }
        }
    }

    private fun field() = compose.onNodeWithTag("pc_link_address")

    @Test
    fun unreachable_offersTheComputersAddress() {
        show(linked.copy(reachable = false))
        text(s.pcLinkAddressEnter).assertDoesNotExist()
        compose.onNodeWithTag("pc_link_connect").assertIsNotEnabled()
        field().performScrollTo().performTextInput("192.168.1.9")
        click(s.pcLinkAddressConnect)
        assertEquals(listOf("connect 192.168.1.9"), calls)
    }

    @Test
    fun reachable_keepsTheAddressBehindASmallButton() {
        show(linked)
        field().assertDoesNotExist()
        click(s.pcLinkAddressEnter)
        field().performScrollTo().performTextInput("10.0.0.2:53318")
        field().performImeAction()
        assertEquals(listOf("connect 10.0.0.2:53318"), calls)
    }

    @Test
    fun notLinkedOrRevoked_offersNoAddress() {
        show(linked.copy(revoked = true, reachable = false))
        field().assertDoesNotExist()
        text(s.pcLinkAddressEnter).assertDoesNotExist()
    }

    @Test
    fun aFailedAddress_isSaidOnce_whereTheFieldIs() {
        show(linked.copy(reachable = false, message = PcLinkMessage.ADDRESS_OTHER_DEVICE))
        text(s.pcLinkAddressOtherDevice).assertExists()
    }

    @Test
    fun aSavedAddress_isSaid_thoughTheFieldHasClosed() {
        show(linked.copy(message = PcLinkMessage.ADDRESS_SAVED))
        text(s.pcLinkAddressSaved).assertExists()
        field().assertDoesNotExist()
    }

    @Test
    fun connecting_saysSo_andWaits() {
        show(linked.copy(reachable = false, activity = PcLinkActivity.CONNECTING))
        text(s.pcLinkConnecting).assertExists()
        compose.onNodeWithTag("pc_link_connect").assertIsNotEnabled()
    }

    @Test
    fun times_areGregorianWithWesternDigits() {
        val millis = GregorianCalendar(2026, Calendar.DECEMBER, 25, 15, 5).timeInMillis
        assertEquals("25 Dec 2026, 3:05 PM", pcLinkDateTime(millis, arabic = false))
        val arabic = pcLinkDateTime(millis, arabic = true)
        assertTrue(arabic, arabic.startsWith("25 ديسمبر 2026، 3:05"))
    }

    @Test
    fun arabic_isUsedWhenChosen() {
        show(linked, AppLanguage.AR)
        text(ArabicStrings.pcLinkTitle).assertIsDisplayed()
        text(ArabicStrings.pcLinkLinkedTo("Desk")).assertExists()
    }
}

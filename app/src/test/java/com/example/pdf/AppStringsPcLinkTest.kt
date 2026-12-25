package com.example.pdf

import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsPcLinkTest {

    private fun texts(s: AppStrings): List<String> = listOf(
        s.pcLinkTitle,
        s.pcLinkIntro,
        s.pcLinkScan,
        s.pcLinkInvalidCode,
        s.pcLinkFailed,
        s.pcLinkLinkedTo("Desk"),
        s.pcLinkReachable,
        s.pcLinkUnreachable,
        s.pcLinkLastSync("today"),
        s.pcLinkPending(7),
        s.pcLinkSyncNow,
        s.pcLinkEnabled,
        s.pcLinkSendPrevious,
        s.pcLinkSendPreviousHint,
        s.pcLinkUnlink,
        s.pcLinkRelink,
        s.pcLinkWifiOnly,
        s.pcLinkSkipped(3),
        s.pcLinkNeverSynced,
        s.pcLinkUnlinkConfirm("Desk"),
        s.pcLinkLinking,
        s.pcLinkSyncing,
        s.pcLinkScannerUnavailable,
        s.pcLinkNotLinked,
        s.pcLinkCodeExpired,
        s.pcLinkProgress(2, 5),
        s.pcLinkAddressLabel,
        s.pcLinkAddressHint,
        s.pcLinkAddressConnect,
        s.pcLinkAddressEnter,
        s.pcLinkAddressInvalid,
        s.pcLinkAddressOtherDevice,
        s.pcLinkAddressNoAnswer,
        s.pcLinkAddressSaved,
        s.pcLinkConnecting
    )

    @Test
    fun `every pc link string is non-blank and translated`() {
        val ar = texts(ArabicStrings)
        val en = texts(EnglishStrings)
        for (i in ar.indices) {
            assertTrue(ar[i].isNotBlank())
            assertTrue(en[i].isNotBlank())
            assertNotEquals(en[i], ar[i])
        }
    }

    @Test
    fun `an address that does not answer as the PC is one plain sentence`() {
        assertEquals("Couldn't connect to your computer at this address.", EnglishStrings.pcLinkAddressNoAnswer)
        assertEquals("تعذّر الاتصال بالكمبيوتر على هذا العنوان.", ArabicStrings.pcLinkAddressNoAnswer)
    }

    @Test
    fun `formatted strings carry their value`() {
        for (s in listOf(ArabicStrings, EnglishStrings)) {
            assertTrue(s.pcLinkLinkedTo("Desk").contains("Desk"))
            assertTrue(s.pcLinkLastSync("today").contains("today"))
            assertTrue(s.pcLinkPending(7).contains("7"))
            assertTrue(s.pcLinkSkipped(3).contains("3"))
            assertTrue(s.pcLinkProgress(2, 5).contains("2"))
            assertTrue(s.pcLinkProgress(2, 5).contains("5"))
            assertTrue(s.pcLinkUnlinkConfirm("Desk").contains("Desk"))
        }
    }
}

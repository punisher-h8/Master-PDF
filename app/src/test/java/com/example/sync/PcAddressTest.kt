package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcAddressTest {

    @Test
    fun aPrivateAddress_withOrWithoutAPort() {
        assertEquals(PcAddress("192.168.100.3", null), PcAddress.parse("192.168.100.3"))
        assertEquals(PcAddress("192.168.100.3", 53317), PcAddress.parse("192.168.100.3:53317"))
        assertEquals(PcAddress("10.0.0.2", 1), PcAddress.parse("  10.0.0.2 : 1 "))
        assertEquals(PcAddress("172.16.0.9", 65535), PcAddress.parse("172.16.0.9:65535"))
        assertEquals(PcAddress("169.254.1.1", null), PcAddress.parse("169.254.1.1"))
    }

    @Test
    fun arabicDigits_andTheMarksOfRightToLeftText_areAccepted() {
        val expected = PcAddress("192.168.100.3", 53317)
        assertEquals(expected, PcAddress.parse("١٩٢.١٦٨.١٠٠.٣:٥٣٣١٧"))
        assertEquals(expected, PcAddress.parse("۱۹۲.۱۶۸.۱۰۰.۳:۵۳۳۱۷"))
        assertEquals(expected, PcAddress.parse("١٩٢٫١٦٨٫١٠٠٫٣:٥٣٣١٧"))
        assertEquals(expected, PcAddress.parse("‏192.168.100.3:53317‎"))
        assertEquals(expected, PcAddress.parse("⁦192.168.100.3:53317⁩"))
    }

    @Test
    fun anythingElse_isRefused() {
        val bad = listOf(
            "", "   ", "pc.local", "localhost", "8.8.8.8", "127.0.0.1", "172.32.0.1", "192.168.1",
            "192.168.1.256", "192.168.01.5", "192.168.1.5:0", "192.168.1.5:65536", "192.168.1.5:",
            "192.168.1.5:+80", "192.168.1.5:-1", "192.168.1.5:53317:1", "192.168.1.5:9999999999",
            "https://192.168.1.5", "192.168.1.5/", "[fe80::1]:53317"
        )
        for (text in bad) assertNull(text, PcAddress.parse(text))
    }

    @Test
    fun withoutAPort_theSavedOneComesFirst_thenTheUsualOnes() {
        val tried = PcAddress("192.168.1.5", null).endpoints(savedPort = 53320)
        assertEquals(53320, tried.first().port)
        assertEquals((53317..53327).toSet(), tried.map { it.port }.toSet())
        assertEquals(11, tried.size)
        assertEquals(12, PcAddress("192.168.1.5", null).endpoints(savedPort = 6000).size)
        assertEquals(
            listOf(PcEndpoint("192.168.1.5", 7000)),
            PcAddress("192.168.1.5", 7000).endpoints(savedPort = 53317)
        )
    }
}

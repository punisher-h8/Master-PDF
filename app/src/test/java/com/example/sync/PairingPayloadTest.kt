package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) // org.json is an Android class.
@Config(sdk = [36])
class PairingPayloadTest {

    private val fp = "a".repeat(64)

    private fun json(v: String = "1", port: String = "53317", fingerprint: String = fp) =
        """{"v":$v,"name":"PC","hosts":["192.168.1.5"],"port":$port,"fp":"$fingerprint","code":"abc"}"""

    @Test
    fun parse_valid() {
        val p = PairingPayload.parse(json())!!
        assertEquals("PC", p.pcName)
        assertEquals(53317, p.port)
        assertEquals(listOf("192.168.1.5"), p.hosts)
        assertEquals(fp, p.fingerprintHex)
        assertEquals("abc", p.code)
    }

    @Test
    fun parse_rejectsBadFingerprint() {
        assertNull(PairingPayload.parse("""{"v":1,"name":"PC","hosts":[],"port":53317,"fp":"xyz","code":"c"}"""))
        assertNull(PairingPayload.parse(json(fingerprint = "g".repeat(64))))
    }

    @Test
    fun parse_rejectsOtherVersionAndGarbage() {
        assertNull(PairingPayload.parse("""{"v":2}"""))
        assertNull(PairingPayload.parse(json(v = "2")))
        assertNull(PairingPayload.parse("hello"))
    }

    @Test
    fun parse_rejectsBadPortAndMissingKeys() {
        assertNull(PairingPayload.parse(json(port = "0")))
        assertNull(PairingPayload.parse(json(port = "65536")))
        assertNull(PairingPayload.parse("""{"v":1,"name":"PC","hosts":[],"port":53317,"fp":"$fp"}"""))
        assertNull(PairingPayload.parse("""{"v":1,"name":"PC","port":53317,"fp":"$fp","code":"c"}"""))
    }
}

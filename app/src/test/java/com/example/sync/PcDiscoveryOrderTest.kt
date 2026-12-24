package com.example.sync

import android.content.Context
import android.net.NetworkCapabilities
import android.net.nsd.NsdServiceInfo
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowOpenNetwork::class])
class PcDiscoveryOrderTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun at(host: String, port: Int = 53320) = PcEndpoint(host, port)

    @Test
    fun hostOrder_prefersLastKnownThenNsdThenQr() {
        val order = PcDiscovery.probeOrder(
            "10.0.0.9", 53320,
            listOf(at("10.0.0.7", 53321), at("10.0.0.9")),
            listOf("192.168.1.5", "10.0.0.9")
        )
        assertEquals(listOf(at("10.0.0.9"), at("10.0.0.7", 53321), at("192.168.1.5")), order.likely)
        // Then the same machines on the other ports the PC may have moved to.
        val others = (53317..53327).filter { it != 53320 }
        assertEquals(others.map { at("10.0.0.9", it) } + others.map { at("192.168.1.5", it) }, order.otherPorts)
    }

    @Test
    fun probeOrder_withoutLastHost_usesQrHosts_andNeverRepeats() {
        val order = PcDiscovery.probeOrder(null, 53317, listOf(at("192.168.1.5", 53318)), listOf("192.168.1.5"))
        assertEquals(listOf(at("192.168.1.5", 53318), at("192.168.1.5", 53317)), order.likely)
        assertEquals((53319..53327).map { at("192.168.1.5", it) }, order.otherPorts)
    }

    @Test
    fun nsdService_isTakenOnlyWithTheFingerprintAndALanAddress() {
        fun service(fp: String?, host: String) = NsdServiceInfo().apply {
            if (fp != null) setAttribute("fp", fp)
            @Suppress("DEPRECATION")
            setHost(InetAddress.getByName(host))
            port = 53319
        }
        val prefix = "0123456789abcdef"
        assertEquals(at("192.168.1.5", 53319), PcDiscovery.endpointOf(service(prefix.uppercase(), "192.168.1.5"), prefix))
        assertNull(PcDiscovery.endpointOf(service("f".repeat(16), "192.168.1.5"), prefix))
        assertNull(PcDiscovery.endpointOf(service(null, "192.168.1.5"), prefix))
        assertNull(PcDiscovery.endpointOf(service(prefix, "8.8.8.8"), prefix))
    }

    @Test
    fun movedPort_isFound_andSaved() = runBlocking {
        addWifiNetwork(context)
        val prefs = AppPreferencesRepository(context)
        val deadPort = ServerSocket(0).use { it.localPort }
        TestHttpsServer(53317..53327).use { server ->
            server.handler = { exchange, _ -> exchange.reply(200) }
            val link = server.link().copy(port = deadPort, lastHost = "127.0.0.1")
            prefs.setPcLink(link)

            assertEquals(at("127.0.0.1", server.port), PcDiscovery.findReachableEndpoint(context, link))
            assertEquals(link.copy(port = server.port), prefs.pcLinkFlow.first())
        }
        prefs.setPcLink(null)
    }

    // A server that takes the request and never answers.
    private fun silentServer() = TestHttpsServer().apply { handler = { _, _ -> Thread.sleep(60_000) } }

    @Test
    fun statusProbe_givesUpLongBeforeATransferWould() = runBlocking {
        silentServer().use { server ->
            val client = PcSyncClient(server.link(), at("127.0.0.1", server.port))
            val start = System.nanoTime()
            assertEquals(PcStatus.UNREACHABLE, client.checkStatus())
            assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000)
        }
    }

    @Test
    fun search_endsAtItsDeadline() = runBlocking {
        addWifiNetwork(context)
        silentServer().use { server ->
            val link = server.link().copy(lastHost = "127.0.0.1")
            val start = System.nanoTime()
            assertNull(PcDiscovery.findReachableEndpoint(context, link, deadlineMs = 500))
            // The first probe alone would take longer.
            assertTrue((System.nanoTime() - start) / 1_000_000 < 2_500)
        }
    }

    @Test
    fun withoutWifi_thePcIsNotEvenLookedFor() = runBlocking {
        TestHttpsServer().use { server ->
            server.handler = { exchange, _ -> exchange.reply(200) }
            val link = server.link().copy(lastHost = "127.0.0.1")
            addNetwork(context, NetworkCapabilities.TRANSPORT_CELLULAR)
            assertNull(PcDiscovery.findReachableEndpoint(context, link))
            addNetwork(context, NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI)
            assertNull(PcDiscovery.findReachableEndpoint(context, link))
            assertTrue(server.requests.isEmpty())
        }
    }

    // One test for the whole stored link: the DataStore is a process-wide singleton.
    @Test
    fun pairingPreferences_andReachableHost() = runBlocking {
        addWifiNetwork(context)
        val prefs = AppPreferencesRepository(context)
        prefs.setPcLink(null)
        prefs.setPcLastEndpoint("a".repeat(64), "10.0.0.1", 53318)
        assertNull(prefs.pcLinkFlow.first())

        TestHttpsServer().use { server ->
            server.handler = { exchange, _ -> exchange.reply(401) }
            val link = server.link()
            prefs.setPcLink(link)
            assertEquals(link, prefs.pcLinkFlow.first())
            // A search that ends after another PC was paired must not touch the new link.
            prefs.setPcLastEndpoint("a".repeat(64), "10.0.0.1", 53318)
            assertEquals(link, prefs.pcLinkFlow.first())
            prefs.setPcSyncEnabled(false)
            assertEquals(false, prefs.pcLinkFlow.first()!!.enabled)

            // A PC that no longer accepts the token is still found.
            assertEquals(at("127.0.0.1", server.port), PcDiscovery.findReachableEndpoint(context, link))
            assertEquals("127.0.0.1", prefs.pcLinkFlow.first()!!.lastHost)

            // Some other server at the address is not this PC.
            assertNull(PcDiscovery.findReachableEndpoint(context, server.link("0".repeat(64))))
        }

        prefs.setPcLink(null)
        assertNull(prefs.pcLinkFlow.first())
    }
}

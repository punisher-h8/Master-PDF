package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcDiscoveryOrderTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun hostOrder_prefersLastKnownThenNsdThenQr() {
        assertEquals(
            listOf("10.0.0.9", "10.0.0.7", "192.168.1.5"),
            PcDiscovery.hostOrder("10.0.0.9", listOf("10.0.0.7", "10.0.0.9"), listOf("192.168.1.5"))
        )
        assertEquals(listOf("192.168.1.5"), PcDiscovery.hostOrder(null, emptyList(), listOf("192.168.1.5")))
    }

    // One test for the whole stored link: the DataStore is a process-wide singleton.
    @Test
    fun pairingPreferences_andReachableHost() = runBlocking {
        // Robolectric's Wi-Fi network cannot open connections; without it the default one is used.
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
        val prefs = AppPreferencesRepository(context)
        prefs.setPcLink(null)
        prefs.setPcLastHost("10.0.0.1")
        assertNull(prefs.pcLinkFlow.first())

        TestHttpsServer().use { server ->
            server.handler = { exchange, _ -> exchange.reply(401) }
            val link = server.link()
            prefs.setPcLink(link)
            assertEquals(link, prefs.pcLinkFlow.first())
            prefs.setPcSyncEnabled(false)
            assertEquals(false, prefs.pcLinkFlow.first()!!.enabled)

            // A PC that no longer accepts the token is still found.
            assertEquals("127.0.0.1", PcDiscovery.findReachableHost(context, link))
            assertEquals("127.0.0.1", prefs.pcLinkFlow.first()!!.lastHost)

            // Some other server at the address is not this PC.
            assertNull(PcDiscovery.findReachableHost(context, server.link("0".repeat(64))))
        }

        prefs.setPcLink(null)
        assertNull(prefs.pcLinkFlow.first())
    }
}

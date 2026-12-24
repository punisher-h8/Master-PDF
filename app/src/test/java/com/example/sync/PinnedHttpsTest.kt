package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.IOException
import java.net.URL
import java.security.cert.CertificateException
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PinnedHttpsTest {

    private val server = TestHttpsServer()

    @After
    fun tearDown() = server.close()

    private fun url() = URL("https://127.0.0.1:${server.port}/v1/status")

    @Test
    fun certPin_matchesOnlySameBytes() {
        val der = byteArrayOf(1, 2, 3)
        assertTrue(CertPin.matches(CertPin.sha256Hex(der), der))
        assertFalse(CertPin.matches(CertPin.sha256Hex(der), byteArrayOf(1, 2, 4)))
    }

    @Test
    fun lanNetwork_isWifiAndNeverAVpnOrMobileData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val shadow = shadowOf(manager)

        fun only(vararg transports: Int): Network? {
            shadow.clearAllNetworks()
            val network = ShadowNetwork.newInstance(1)
            val capabilities = ShadowNetworkCapabilities.newInstance()
            transports.forEach { shadowOf(capabilities).addTransportType(it) }
            shadow.addNetwork(network, ShadowNetworkInfo.newInstance(null, 0, 0, true, true))
            shadow.setNetworkCapabilities(network, capabilities)
            return lanNetwork(context)
        }

        assertNotNull(only(NetworkCapabilities.TRANSPORT_WIFI))
        assertNotNull(only(NetworkCapabilities.TRANSPORT_ETHERNET))
        assertNull(only(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertNull(only(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI))
    }

    @Test
    fun rightPin_accepted() {
        server.handler = { exchange, _ -> exchange.reply(200, "ok") }
        val connection = pinnedConnection(url(), server.fingerprint.uppercase())
        assertEquals(200, connection.responseCode)
    }

    @Test
    fun wrongPin_rejected_beforeAnythingIsSent() {
        server.handler = { exchange, _ -> exchange.reply(200, "ok") }
        val connection = pinnedConnection(url(), "0".repeat(64))
        assertThrows(IOException::class.java) { connection.responseCode }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun trustManager_rejectsEmptyChain() {
        val trust = PinnedTrustManager("0".repeat(64))
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(emptyArray(), "RSA") }
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(null, "RSA") }
    }

    @Test
    fun permissiveSettings_stayOnThePinnedConnection() {
        val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
        val factory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val connection = pinnedConnection(url(), server.fingerprint)
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(HttpsURLConnection.getDefaultHostnameVerifier() === verifier)
        assertTrue(HttpsURLConnection.getDefaultSSLSocketFactory() === factory)
    }
}

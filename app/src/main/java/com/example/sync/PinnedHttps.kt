package com.example.sync

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Compares certificates with the fingerprint taken from the PC's QR code. */
object CertPin {
    fun sha256Hex(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

    fun matches(expectedHex: String, der: ByteArray): Boolean = sha256Hex(der).equals(expectedHex, ignoreCase = true)
}

/** Trusts exactly one server certificate: the pinned one. */
@SuppressLint("CustomX509TrustManager") // Stricter than the default: only the pinned leaf passes.
internal class PinnedTrustManager(private val fingerprintHex: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No server certificate")
        if (!CertPin.matches(fingerprintHex, leaf.encoded)) {
            throw CertificateException("The server certificate is not the paired one")
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates are not used")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

// The PC's certificate is self-signed and names no host, and its address changes with the network.
// PinnedTrustManager has already required that exact certificate during the handshake, so there is
// nothing left for a hostname check to add. Set on pinned connections only, never as the default.
@SuppressLint("BadHostnameVerifier")
private val pinReplacesHostname = HostnameVerifier { _, _ -> true }

/** A connection that only talks to the server holding the pinned certificate. */
fun pinnedConnection(url: URL, fingerprintHex: String, network: Network? = null): HttpsURLConnection {
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf(PinnedTrustManager(fingerprintHex)), null)
    // A LAN address is never reached through a proxy.
    val connection = network?.openConnection(url, Proxy.NO_PROXY) ?: url.openConnection(Proxy.NO_PROXY)
    return (connection as HttpsURLConnection).apply {
        sslSocketFactory = context.socketFactory
        hostnameVerifier = pinReplacesHostname
        instanceFollowRedirects = false
    }
}

/** Whether this app's traffic goes through a VPN by default. */
fun isVpnActive(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}

/**
 * The Wi-Fi or Ethernet network, if there is one. Requests to the PC need it, and go through it
 * unless a VPN forbids that: Android sends them over mobile data when the Wi-Fi has no internet.
 */
@Suppress("DEPRECATION") // allNetworks: a one-off lookup, a network callback would be overkill.
fun lanNetwork(context: Context): Network? {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
    return manager.allNetworks.firstOrNull { network ->
        val capabilities = manager.getNetworkCapabilities(network) ?: return@firstOrNull false
        !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }
}

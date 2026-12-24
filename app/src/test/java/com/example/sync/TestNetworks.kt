package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.Proxy
import java.net.URL
import java.net.URLConnection

/** Makes the networks of a test open real connections, which Robolectric's own cannot. */
@Implements(Network::class)
class ShadowOpenNetwork : ShadowNetwork() {
    @Implementation
    protected fun openConnection(url: URL, proxy: Proxy): URLConnection = url.openConnection(proxy)
}

/** Leaves the device without any network. */
fun noNetwork(context: Context) =
    shadowOf(context.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()

/** Leaves the device with one network, of these transports. */
fun addNetwork(context: Context, vararg transports: Int) {
    val shadow = shadowOf(context.getSystemService(ConnectivityManager::class.java))
    shadow.clearAllNetworks()
    val network = ShadowNetwork.newInstance(1)
    val capabilities = ShadowNetworkCapabilities.newInstance()
    transports.forEach { shadowOf(capabilities).addTransportType(it) }
    @Suppress("DEPRECATION") // addNetwork still wants a NetworkInfo.
    shadow.addNetwork(network, org.robolectric.shadows.ShadowNetworkInfo.newInstance(null, 0, 0, true, true))
    shadow.setNetworkCapabilities(network, capabilities)
}

fun addWifiNetwork(context: Context) = addNetwork(context, NetworkCapabilities.TRANSPORT_WIFI)

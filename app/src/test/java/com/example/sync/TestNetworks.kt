package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Leaves the device with one network, of these transports. It cannot open real connections. */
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

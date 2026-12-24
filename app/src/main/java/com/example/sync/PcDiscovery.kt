package com.example.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.example.data.AppPreferencesRepository
import com.example.data.PcLink
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

/** Finds the paired PC again after its address has changed. */
object PcDiscovery {
    private const val SERVICE_TYPE = "_masterpdfsync._tcp"
    private const val FINGERPRINT_PREFIX_LENGTH = 16
    private const val RESOLVE_RETRY_MS = 200L

    // Older Android versions fail a resolve while another one is running.
    private val resolveLock = Mutex()

    fun hostOrder(lastHost: String?, nsdHosts: List<String>, qrHosts: List<String>): List<String> =
        (listOfNotNull(lastHost) + nsdHosts + qrHosts).distinct()

    /** The IPv4 addresses advertised with this fingerprint. Empty if NSD is not available. */
    suspend fun discoverNsd(context: Context, fingerprintPrefix: String, timeoutMs: Long = 4000): List<String> {
        val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return emptyList()
        val services = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                services.trySend(serviceInfo)
            }

            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                services.close()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        }
        val hosts = LinkedHashSet<String>()
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(timeoutMs) {
                for (service in services) {
                    val resolved = resolve(manager, service) ?: continue
                    val fingerprint = resolved.attributes["fp"]?.toString(Charsets.UTF_8)
                    if (fingerprint.equals(fingerprintPrefix, ignoreCase = true)) {
                        ipv4(resolved)?.let(hosts::add)
                    }
                }
            }
        } catch (e: IllegalArgumentException) {
            // NSD refused the request; the addresses from the QR code are still there.
        } catch (e: SecurityException) {
            // Not allowed to look around the network.
        } finally {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (e: IllegalArgumentException) {
                // Discovery never started.
            }
        }
        return hosts.toList()
    }

    /**
     * The first address where the paired PC answers, saved as the last known one. That includes a PC
     * that no longer accepts the token: [PcSyncClient.checkStatus] tells the two apart.
     */
    suspend fun findReachableHost(context: Context, link: PcLink): String? {
        suspend fun answers(host: String) =
            PcSyncClient(link, host, context.applicationContext).checkStatus() != PcStatus.UNREACHABLE

        // The last address usually still works, and trying it first saves the wait for discovery.
        val found = link.lastHost?.takeIf { answers(it) }
            ?: hostOrder(
                link.lastHost,
                discoverNsd(context, link.fingerprintHex.take(FINGERPRINT_PREFIX_LENGTH)),
                link.qrHosts
            ).firstOrNull { it != link.lastHost && answers(it) }
        if (found != null) AppPreferencesRepository(context.applicationContext).setPcLastHost(found)
        return found
    }

    private suspend fun resolve(manager: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
        resolveLock.withLock {
            var result = resolveOnce(manager, service)
            // A resolve given up on earlier can still be running. The caller's timeout ends the wait.
            while (result.second == NsdManager.FAILURE_ALREADY_ACTIVE) {
                delay(RESOLVE_RETRY_MS)
                result = resolveOnce(manager, service)
            }
            result.first
        }

    @Suppress("DEPRECATION") // resolveService: its replacement needs API 34.
    private suspend fun resolveOnce(manager: NsdManager, service: NsdServiceInfo): Pair<NsdServiceInfo?, Int?> =
        suspendCancellableCoroutine { continuation ->
            val listener = object : NsdManager.ResolveListener {
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    continuation.resume(serviceInfo to null)
                }

                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    continuation.resume(null to errorCode)
                }
            }
            continuation.invokeOnCancellation {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    try {
                        manager.stopServiceResolution(listener)
                    } catch (e: IllegalArgumentException) {
                        // It had already finished.
                    }
                }
            }
            manager.resolveService(service, listener)
        }

    @Suppress("DEPRECATION") // host: hostAddresses needs API 34.
    private fun ipv4(service: NsdServiceInfo): String? {
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.hostAddresses
        } else {
            listOfNotNull(service.host)
        }
        return addresses.firstOrNull { it is Inet4Address }?.hostAddress
    }
}

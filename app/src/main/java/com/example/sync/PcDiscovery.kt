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
import kotlin.coroutines.resume

data class PcEndpoint(val host: String, val port: Int)

/** Where to look for the PC: [likely] first, then [otherPorts] with a short timeout. */
data class ProbeOrder(val likely: List<PcEndpoint>, val otherPorts: List<PcEndpoint>)

/** Finds the paired PC again after its address or port has changed. */
object PcDiscovery {
    private const val SERVICE_TYPE = "_masterpdfsync._tcp"
    internal const val FINGERPRINT_PREFIX_LENGTH = 16
    private const val RESOLVE_RETRY_MS = 200L

    // The PC takes the first of these that is free each time it starts.
    internal val PC_PORTS = 53317..53327
    internal const val OTHER_PORT_CONNECT_TIMEOUT_MS = 1_000
    private const val SEARCH_DEADLINE_MS = 25_000L

    // Older Android versions fail a resolve while another one is running.
    private val resolveLock = Mutex()

    /** [savedPort] is the one that last worked; mDNS says which port it found. */
    fun probeOrder(
        lastHost: String?,
        savedPort: Int,
        nsd: List<PcEndpoint>,
        qrHosts: List<String>
    ): ProbeOrder {
        val saved = listOfNotNull(lastHost).map { PcEndpoint(it, savedPort) }
        val likely = (saved + nsd + qrHosts.map { PcEndpoint(it, savedPort) }).distinct()
        val otherPorts = (listOfNotNull(lastHost) + qrHosts).distinct()
            .flatMap { host -> PC_PORTS.map { PcEndpoint(host, it) } }
            .filter { it !in likely }
        return ProbeOrder(likely, otherPorts)
    }

    /** The LAN endpoints advertised with this fingerprint. Empty if NSD is not available. */
    suspend fun discoverNsd(
        context: Context,
        fingerprintPrefix: String,
        timeoutMs: Long = 4000
    ): List<PcEndpoint> {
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
        val endpoints = LinkedHashSet<PcEndpoint>()
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(timeoutMs) {
                for (service in services) {
                    val resolved = resolve(manager, service) ?: continue
                    endpointOf(resolved, fingerprintPrefix)?.let(endpoints::add)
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
        return endpoints.toList()
    }

    /**
     * The first endpoint where the paired PC answers, saved as the last known one. That includes a PC
     * that no longer accepts the token: [PcSyncClient.checkStatus] tells the two apart. The search as
     * a whole gives up after [deadlineMs]. Without Wi-Fi or Ethernet there is no search.
     */
    suspend fun findReachableEndpoint(
        context: Context,
        link: PcLink,
        deadlineMs: Long = SEARCH_DEADLINE_MS
    ): PcEndpoint? {
        val app = context.applicationContext
        if (lanNetwork(app) == null) return null
        suspend fun answers(endpoint: PcEndpoint) =
            PcSyncClient(link, endpoint, app).checkStatus() != PcStatus.UNREACHABLE

        suspend fun answersQuickly(endpoint: PcEndpoint) = PcSyncClient(
            link, endpoint, app, OTHER_PORT_CONNECT_TIMEOUT_MS, STATUS_READ_TIMEOUT_MS
        ).checkStatus() != PcStatus.UNREACHABLE

        // The last one usually still works, and trying it first saves the wait for discovery.
        val saved = link.lastHost?.let { PcEndpoint(it, link.port) }
        val found = withTimeoutOrNull(deadlineMs) {
            saved?.takeIf { answers(it) } ?: run {
                val nsd = discoverNsd(app, link.fingerprintHex.take(FINGERPRINT_PREFIX_LENGTH))
                val order = probeOrder(link.lastHost, link.port, nsd, link.qrHosts)
                order.likely.firstOrNull { it != saved && answers(it) }
                    ?: order.otherPorts.firstOrNull { answersQuickly(it) }
            }
        }
        if (found != null) {
            AppPreferencesRepository(app).setPcLastEndpoint(link.fingerprintHex, found.host, found.port)
        }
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

    /** Null unless the service carries the paired fingerprint and has a LAN address. */
    @Suppress("DEPRECATION") // host: hostAddresses needs API 34.
    internal fun endpointOf(service: NsdServiceInfo, fingerprintPrefix: String): PcEndpoint? {
        val fingerprint = service.attributes["fp"]?.toString(Charsets.UTF_8)
        if (!fingerprint.equals(fingerprintPrefix, ignoreCase = true)) return null
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.hostAddresses
        } else {
            listOfNotNull(service.host)
        }
        val host = addresses.mapNotNull { it.hostAddress }.firstOrNull(::isLanAddress) ?: return null
        return PcEndpoint(host, service.port)
    }
}

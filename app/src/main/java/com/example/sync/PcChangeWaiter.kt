package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.AppPreferencesRepository
import com.example.data.PcLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** How the PC answered a question about its list of files. */
sealed interface ChangesAnswer {
    data class Version(val version: Long) : ChangesAnswer

    /** The PC removed this link. */
    object Unauthorized : ChangesAnswer

    /** An older program on the PC. */
    object NotSupported : ChangesAnswer
}

/** `GET /v1/changes` on the PC. */
fun interface PcChangesApi {
    /**
     * The PC answers at once if [since] is null or not its current version, and otherwise holds the
     * request until the version changes, for 25 seconds at most. Throws IOException on failure.
     */
    suspend fun changes(since: Long?): ChangesAnswer
}

/**
 * While [run] runs, waits for the list of files on the paired PC to change and has a sync pass run
 * when it does. It is run only while the app is in the foreground: cancelling it ends the request in
 * progress, but not a pass. It takes no lock that a pass needs.
 */
class PcChangeWaiter internal constructor(
    private val links: Flow<PcLink?>,
    private val client: (PcLink, PcEndpoint) -> PcChangesApi,
    private val findEndpoint: suspend (PcLink) -> PcEndpoint?,
    /** The Wi-Fi or Ethernet network there is, or null, each time that changes. */
    private val lan: Flow<Any?>,
    /** Runs a pass, or waits for one, and says whether it saw what the PC has. */
    private val onChanged: suspend () -> Boolean,
    private val onRevoked: suspend (deviceToken: String) -> Unit,
    private val onBackground: () -> Unit,
    private val now: () -> Long,
    private val log: (String) -> Unit = { Log.i("PcChangeWaiter", it) }
) {
    private val single = Mutex()

    // Kept while the app is in the background, so that what changed meanwhile is seen. Only for the
    // pairing it came from, and never beyond the process.
    private var pairing: String? = null
    private var version: Long? = null

    // The last search for the PC since it last answered. Kept here, as what a search finds restarts
    // the wait.
    private var searchedAt: Long? = null
    private var searchedOn: Any? = null

    /** The pairings whose PC program does not have this, until the app starts again. */
    private val unsupported = mutableSetOf<String>()

    /** Runs until cancelled. A second call waits for the first to end. */
    suspend fun run() = single.withLock {
        log("started")
        // A program on the computer that was older when the app started may have been updated since.
        unsupported.clear()
        try {
            links.map { link -> link?.takeIf { it.isActive } }
                // Another address is used at once; other changes leave the request waiting.
                .distinctUntilChangedBy { link -> link?.let { listOf(it.deviceToken, it.lastHost, it.port) } }
                .collectLatest { link ->
                    if (link?.deviceToken != pairing) {
                        pairing = link?.deviceToken
                        version = null
                        searchedAt = null
                    }
                    if (link != null) {
                        guarded {
                            lan.distinctUntilChanged().collectLatest { network ->
                                log(if (network != null) "network up" else "network down")
                                if (network != null) guarded { waitOn(link, network) }
                            }
                        }
                    }
                }
        } finally {
            log("stopped")
            onBackground()
        }
    }

    private suspend fun waitOn(link: PcLink, network: Any) {
        try {
            keepAsking(link, network)
        } catch (e: CancellationException) {
            log("cancelled")
            throw e
        }
    }

    private suspend fun keepAsking(link: PcLink, network: Any) {
        var wait = FIRST_WAIT_MS
        var failed = false
        suspend fun backOff() {
            log("backing off $wait ms")
            delay(wait)
            wait = minOf(wait * 2, LONGEST_WAIT_MS)
        }

        while (link.deviceToken !in unsupported) {
            val saved = link.lastHost?.let { PcEndpoint(it, link.port) }
            // The PC may have moved: it is looked for once, and then only now and then.
            val search = (failed || saved == null) && searchedAt.let {
                it == null || now() - it >= SEARCH_AGAIN_MS || network != searchedOn
            }
            if (search) {
                searchedAt = now()
                searchedOn = network
            }
            val endpoint = if (!search) {
                saved
            } else {
                log("searching")
                try {
                    findEndpoint(link)
                } catch (e: CancellationException) {
                    // Cut short, by leaving the app for example: it is still to be done.
                    searchedAt = null
                    throw e
                }
            }
            val since = version
            val asked = now()
            if (endpoint != null) log(if (since == null) "asking since=none" else "asking since=set")
            val answer = try {
                endpoint?.let { client(link, it).changes(since) }
            } catch (e: IOException) {
                log("failed ${e.javaClass.simpleName}")
                null
            }
            if (endpoint == null) log("no endpoint")
            failed = answer == null
            when (answer) {
                null -> backOff()
                ChangesAnswer.NotSupported -> {
                    log("not supported")
                    unsupported.add(link.deviceToken)
                }
                ChangesAnswer.Unauthorized -> {
                    log("refused")
                    onRevoked(link.deviceToken)
                    return
                }
                is ChangesAnswer.Version -> {
                    searchedAt = null
                    // Also the first answer of a pairing: what is already there has to be fetched.
                    val changed = since != answer.version
                    log("answered ${if (changed) "changed" else "unchanged"} after ${now() - asked} ms")
                    if (changed) {
                        log("pass started")
                        val complete = onChanged()
                        log("pass finished complete=$complete")
                        if (!complete) {
                            // Not recorded, so the PC says it again at once.
                            backOff()
                            continue
                        }
                    }
                    version = answer.version
                    // Nothing new, and not held: asking again at once would be a busy loop.
                    if (!changed && now() - asked < HELD_AT_LEAST_MS) backOff() else wait = FIRST_WAIT_MS
                }
            }
        }
    }

    // Nothing here is worth a crash of the app.
    private suspend fun guarded(work: suspend () -> Unit) {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PcChangeWaiter", "Stopped: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val FIRST_WAIT_MS = 2_000L
        private const val LONGEST_WAIT_MS = 60_000L
        private const val HELD_AT_LEAST_MS = 1_000L
        private const val SEARCH_AGAIN_MS = 5 * 60_000L

        private var shared: PcChangeWaiter? = null

        /** The one of the app. Call from the main thread. */
        fun shared(context: Context): PcChangeWaiter = shared ?: create(context.applicationContext).also { shared = it }

        internal fun create(app: Context): PcChangeWaiter {
            val prefs = AppPreferencesRepository(app)
            val passes = PcPassRunner.shared
            return PcChangeWaiter(
                links = prefs.pcLinkFlow,
                client = { link, endpoint -> PcSyncClient(link, endpoint, app) },
                findEndpoint = { PcDiscovery.findReachableEndpoint(app, it) },
                lan = lanNetworks(app),
                // An automatic pass: the backoffs of failed files hold.
                onChanged = { passes.request { PcSyncEngine.create(app).runOnce().complete }.await() },
                onRevoked = {
                    prefs.setPcRevoked(it)
                    passes.cancel()
                },
                onBackground = passes::dropWaiting,
                now = SystemClock::elapsedRealtime
            )
        }
    }
}

/** [lanNetwork] as it comes and goes. The system is listened to only while this is collected. */
internal fun lanNetworks(context: Context): Flow<Network?> = callbackFlow {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val up = LinkedHashSet<Network>()
    lanNetwork(context)?.let(up::add)
    trySend(up.firstOrNull())
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            up.add(network)
            trySend(up.firstOrNull())
        }

        override fun onLost(network: Network) {
            up.remove(network)
            trySend(up.firstOrNull())
        }
    }
    // Either of the two, and no VPN: a request asks for that unless told otherwise.
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        .build()
    manager.registerNetworkCallback(request, callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}

/** Runs [wait] while this is in the foreground, and cancels it when it is not. */
fun LifecycleOwner.waitWhileStarted(wait: suspend () -> Unit) {
    lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { wait() } }
}

package com.example.sync

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.data.AppPreferencesRepository
import com.example.data.PcLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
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
 * While [run] runs, waits for the list of files on the paired PC to change and asks for a sync pass
 * when it does. It is run only while the app is in the foreground: cancelling it ends the request in
 * progress. It takes no lock that a pass needs.
 */
class PcChangeWaiter internal constructor(
    private val links: Flow<PcLink?>,
    private val client: (PcLink, PcEndpoint) -> PcChangesApi,
    private val findEndpoint: suspend (PcLink) -> PcEndpoint?,
    private val onLan: () -> Boolean,
    private val onChanged: suspend () -> Unit,
    private val onRevoked: suspend (deviceToken: String) -> Unit,
    private val now: () -> Long
) {
    private val single = Mutex()

    // Kept while the app is in the background, so that what changed meanwhile is seen. Only for the
    // pairing it came from, and never beyond the process.
    private var pairing: String? = null
    private var version: Long? = null

    /** The pairings whose PC program does not have this, until the app starts again. */
    private val unsupported = mutableSetOf<String>()

    /** Runs until cancelled. A second call waits for the first to end. */
    suspend fun run() = single.withLock {
        links.map { link -> link?.takeIf { it.isActive } }
            // Another address is used at once; other changes leave the request waiting.
            .distinctUntilChangedBy { link -> link?.let { listOf(it.deviceToken, it.lastHost, it.port) } }
            .collectLatest { link ->
                if (link?.deviceToken != pairing) {
                    pairing = link?.deviceToken
                    version = null
                }
                if (link != null) guarded { waitOn(link) }
            }
    }

    private suspend fun waitOn(link: PcLink) {
        var wait = FIRST_WAIT_MS
        var failed = false
        suspend fun backOff() {
            delay(wait)
            wait = minOf(wait * 2, LONGEST_WAIT_MS)
        }

        while (link.deviceToken !in unsupported) {
            if (!onLan()) {
                backOff()
                continue
            }
            val saved = link.lastHost?.let { PcEndpoint(it, link.port) }
            // After a failure the PC may have moved. What the search finds restarts this.
            val endpoint = if (failed || saved == null) findEndpoint(link) else saved
            val since = version
            val asked = now()
            val answer = try {
                endpoint?.let { client(link, it).changes(since) }
            } catch (e: IOException) {
                null
            }
            failed = answer == null
            when (answer) {
                null -> backOff()
                ChangesAnswer.NotSupported -> unsupported.add(link.deviceToken)
                ChangesAnswer.Unauthorized -> {
                    onRevoked(link.deviceToken)
                    return
                }
                is ChangesAnswer.Version -> {
                    val changed = since != null && since != answer.version
                    // First, so that a change is not forgotten if this is cancelled here.
                    if (changed) onChanged()
                    version = answer.version
                    // Nothing new, and not held: asking again at once would be a busy loop.
                    if (since == answer.version && now() - asked < HELD_AT_LEAST_MS) {
                        backOff()
                    } else {
                        wait = FIRST_WAIT_MS
                    }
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

        private var shared: PcChangeWaiter? = null

        /** The one of the app. Call from the main thread. */
        fun shared(context: Context): PcChangeWaiter = shared ?: create(context.applicationContext).also { shared = it }

        private fun create(app: Context): PcChangeWaiter {
            val prefs = AppPreferencesRepository(app)
            return PcChangeWaiter(
                links = prefs.pcLinkFlow,
                client = { link, endpoint -> PcSyncClient(link, endpoint, app) },
                findEndpoint = { PcDiscovery.findReachableEndpoint(app, it) },
                onLan = { lanNetwork(app) != null },
                onChanged = { PcSyncScheduler.startRun(app) },
                onRevoked = prefs::setPcRevoked,
                now = SystemClock::elapsedRealtime
            )
        }
    }
}

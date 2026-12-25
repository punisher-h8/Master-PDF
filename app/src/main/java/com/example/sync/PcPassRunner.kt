package com.example.sync

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs the sync passes asked for while the app is in the foreground, at once and without WorkManager,
 * whose network constraint may never be met on a Wi-Fi without internet. However many are asked for,
 * one runs and at most one waits. They run in [scope], so that whoever asked can stop waiting without
 * ending a transfer.
 */
class PcPassRunner internal constructor(
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = { Log.i("PcPassRunner", it) }
) {

    private class Pass(val work: suspend () -> Boolean) {
        /** What the pass reported; false if it failed, was cancelled or never ran. */
        val reached = CompletableDeferred<Boolean>()
    }

    private var running: Job? = null
    private var waiting: Pass? = null

    /** The answer of the pass that will have started after this call. [work] says if it reached the PC. */
    @Synchronized
    fun request(work: suspend () -> Boolean): Deferred<Boolean> {
        waiting?.let { return it.reached }
        val pass = Pass(work)
        if (running == null) start(pass) else waiting = pass
        return pass.reached
    }

    /** Forgets the pass that has not started. */
    @Synchronized
    fun dropWaiting() {
        waiting?.reached?.complete(false)
        waiting = null
    }

    /** Also ends the pass in progress. */
    @Synchronized
    fun cancel() {
        dropWaiting()
        running?.cancel()
    }

    private fun start(pass: Pass) {
        var reached = false
        val job = scope.launch {
            log("pass started")
            try {
                reached = pass.work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Errors too: one damaged PDF must not crash the app each time it starts.
                // The message could name a document.
                Log.w("PcPassRunner", "Sync pass failed: ${e.javaClass.simpleName}")
            }
        }
        running = job
        // Also called for a pass that is cancelled before it starts.
        job.invokeOnCompletion { finished(pass, reached) }
    }

    @Synchronized
    private fun finished(pass: Pass, reached: Boolean) {
        log("pass ended reached=$reached")
        running = null
        pass.reached.complete(reached)
        waiting?.let {
            waiting = null
            start(it)
        }
    }

    companion object {
        /** The one of the app. */
        val shared = PcPassRunner(CoroutineScope(SupervisorJob() + Dispatchers.IO))
    }
}

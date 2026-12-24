package com.example.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers PC files that could not be taken in, so that they are not downloaded again in every
 * pass. The wait starts at a minute and doubles with each failure, up to an hour. A new version of a
 * file is not held back. [now] is in milliseconds.
 */
internal class PullBackoff(private val now: () -> Long) {
    private class Failure(val sha256: String, val at: Long, val wait: Long)

    private val failures = ConcurrentHashMap<String, Failure>()

    fun isWaiting(fileId: String, sha256: String): Boolean {
        val failure = failures[fileId] ?: return false
        return failure.sha256 == sha256 && now() - failure.at < failure.wait
    }

    fun failed(fileId: String, sha256: String) {
        val previous = failures[fileId]?.takeIf { it.sha256 == sha256 }
        val wait = if (previous == null) FIRST_WAIT_MS else minOf(previous.wait * 2, LONGEST_WAIT_MS)
        failures[fileId] = Failure(sha256, now(), wait)
    }

    fun succeeded(fileId: String) {
        failures.remove(fileId)
    }

    fun clear() = failures.clear()

    private companion object {
        const val FIRST_WAIT_MS = 60_000L
        const val LONGEST_WAIT_MS = 60 * 60_000L
    }
}

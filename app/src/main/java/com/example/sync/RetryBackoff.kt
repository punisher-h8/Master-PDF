package com.example.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers files that could not be transferred, so that they are not transferred again in full in
 * every pass. The wait starts at a minute and doubles with each failure, up to an hour. A new version
 * of a file is not held back. [now] is in milliseconds.
 */
internal class RetryBackoff(private val now: () -> Long) {
    private class Failure(val version: String, val at: Long, val wait: Long)

    private val failures = ConcurrentHashMap<String, Failure>()

    fun isWaiting(key: String, version: String): Boolean {
        val failure = failures[key] ?: return false
        return failure.version == version && now() - failure.at < failure.wait
    }

    fun failed(key: String, version: String) {
        val previous = failures[key]?.takeIf { it.version == version }
        val wait = if (previous == null) FIRST_WAIT_MS else minOf(previous.wait * 2, LONGEST_WAIT_MS)
        failures[key] = Failure(version, now(), wait)
    }

    fun succeeded(key: String) {
        failures.remove(key)
    }

    fun clear() = failures.clear()

    private companion object {
        const val FIRST_WAIT_MS = 60_000L
        const val LONGEST_WAIT_MS = 60 * 60_000L
    }
}

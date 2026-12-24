package com.example.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers PC files that could not be taken in, so that they are not downloaded again in every
 * pass. A new version of a file is not held back. [now] is in milliseconds.
 */
internal class PullBackoff(private val now: () -> Long) {
    private class Failure(val sha256: String, val at: Long)

    private val failures = ConcurrentHashMap<String, Failure>()

    fun isWaiting(fileId: String, sha256: String): Boolean {
        val failure = failures[fileId] ?: return false
        if (failure.sha256 == sha256 && now() - failure.at < RETRY_AFTER_MS) return true
        failures.remove(fileId)
        return false
    }

    fun failed(fileId: String, sha256: String) {
        failures[fileId] = Failure(sha256, now())
    }

    private companion object {
        const val RETRY_AFTER_MS = 60 * 60_000L
    }
}

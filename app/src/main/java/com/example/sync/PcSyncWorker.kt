package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Runs one sync pass. It always succeeds: whatever is left waits for the next trigger. */
class PcSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        try {
            PcSyncEngine.create(applicationContext).runOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The message could name a document.
            Log.w("PcSyncWorker", "Sync pass failed: ${e.javaClass.simpleName}")
        }
        return Result.success()
    }
}

/**
 * Ends the wait for more changes and starts the real run. Being separate, it can be replaced by the
 * next change without cancelling an upload.
 */
class PcSyncTriggerWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        PcSyncScheduler.startRun(applicationContext)
        return Result.success()
    }
}

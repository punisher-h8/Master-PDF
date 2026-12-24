package com.example.drive

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Runs one pass, again later if the network or Drive was the problem. */
class DriveBackupWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = try {
        when (DriveBackupEngine.create(applicationContext).runOnce()) {
            PassResult.DONE -> Result.success()
            PassResult.RETRY -> Result.retry()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The message could name a document.
        Log.w("DriveBackupWorker", "Pass failed: ${e.javaClass.simpleName}")
        Result.success()
    }
}

/**
 * Ends the wait for more changes and starts the real run. Being separate, it can be replaced by the next
 * change without cancelling an upload.
 */
class DriveBackupTriggerWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        DriveBackupScheduler.startRun(applicationContext)
        return Result.success()
    }
}

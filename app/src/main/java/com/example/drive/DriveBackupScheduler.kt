package com.example.drive

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Decides when backups run. Nothing here throws, and nothing is scheduled unless the signed-in user has
 * the backup on or has deleted a document whose Drive file must go.
 */
object DriveBackupScheduler {
    internal const val SOON = "drive-backup-soon"
    internal const val RUN = "drive-backup-run"
    internal const val DAILY = "drive-backup-daily"
    private const val SOON_DELAY_SECONDS = 10L
    private const val FIRST_BACKOFF_SECONDS = 30L

    /** The class of the uploads to Firebase Storage, up to version 1.1.0. WorkManager tags work with it. */
    private const val OLD_UPLOAD_WORKER = "com.example.cloud.CloudUploadWorker"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wifiOnly = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()

    /** Call after any change. A burst of changes leads to one pass. */
    fun requestSoon(context: Context) = launchIfWanted(context) { manager ->
        val request = OneTimeWorkRequestBuilder<DriveBackupTriggerWorker>()
            .setInitialDelay(SOON_DELAY_SECONDS, TimeUnit.SECONDS)
            .setConstraints(wifiOnly)
            .build()
        manager.enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
    }

    fun ensureDaily(context: Context) = launchIfWanted(context) { manager ->
        val request = PeriodicWorkRequestBuilder<DriveBackupTriggerWorker>(1, TimeUnit.DAYS)
            .setConstraints(wifiOnly)
            .build()
        manager.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** The user asks for it: without the wait for more changes or for a backoff to end. */
    fun runNow(context: Context) = launchIfWanted(context) { enqueueRun(it, now = true) }

    /** Queues a pass. Returns once it is stored, so that the calling worker cannot end too early. */
    internal suspend fun startRun(context: Context) = ifWanted(context) { enqueueRun(it, now = false) }

    private suspend fun enqueueRun(manager: WorkManager, now: Boolean) {
        val states = manager.getWorkInfosForUniqueWorkFlow(RUN).first().map { it.state }
        val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
            .setConstraints(wifiOnly)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        manager.enqueueUniqueWork(RUN, policyFor(states, now), request).await()
    }

    /** A pass in progress is never stopped, and one that has yet to start will see every change by itself. */
    internal fun policyFor(states: List<WorkInfo.State>, now: Boolean): ExistingWorkPolicy {
        val running = WorkInfo.State.RUNNING in states
        val waiting = states.any { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }
        return when {
            !waiting -> ExistingWorkPolicy.APPEND_OR_REPLACE
            now && !running -> ExistingWorkPolicy.REPLACE
            else -> ExistingWorkPolicy.KEEP
        }
    }

    /** Also ends a pass in progress. */
    fun cancelAll(context: Context) = guarded {
        val manager = WorkManager.getInstance(context)
        listOf(SOON, RUN, DAILY).forEach(manager::cancelUniqueWork)
    }

    /** Once after the update: the uploads that never worked must not be tried forever. */
    suspend fun cancelOldUploads(context: Context) = guarded {
        val prefs = AppPreferencesRepository(context)
        if (prefs.oldUploadsCancelled()) return@guarded
        WorkManager.getInstance(context).cancelAllWorkByTag(OLD_UPLOAD_WORKER).await()
        prefs.setOldUploadsCancelled()
    }

    // The settings are read from disk, so not on the caller's thread.
    private fun launchIfWanted(context: Context, schedule: suspend (WorkManager) -> Unit) {
        val app = context.applicationContext
        scope.launch { ifWanted(app, schedule) }
    }

    private suspend fun ifWanted(context: Context, schedule: suspend (WorkManager) -> Unit) = guarded {
        val account = DriveSession.current() ?: return@guarded
        val wanted = AppPreferencesRepository(context).driveBackupFlow(account.uid).first().enabled == true ||
            FolioDatabase.getInstance(context).driveBackupDao().deletionCount(account.uid) > 0
        if (wanted) schedule(WorkManager.getInstance(context))
    }

    // WorkManager throws when it is not initialized. A backup that is not scheduled is not worth a crash.
    private inline fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DriveBackupScheduler", "Not scheduled: ${e.javaClass.simpleName}")
        }
    }
}

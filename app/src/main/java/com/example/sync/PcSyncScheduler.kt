package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import com.example.data.AppPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Decides when sync passes run. Every function returns at once and never throws, and nothing is
 * scheduled unless a PC is linked and sync is on.
 */
object PcSyncScheduler {
    internal const val SOON = "pc-sync-soon"
    internal const val RUN = "pc-sync-run"
    internal const val PERIODIC = "pc-sync-periodic"
    private const val SOON_DELAY_SECONDS = 5L
    private const val PERIOD_MINUTES = 15L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wifiOnly = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()

    /** Call after any change. A burst of changes leads to one pass. */
    fun requestSoon(context: Context) = launchIfLinked(context) { manager ->
        val request = OneTimeWorkRequestBuilder<PcSyncTriggerWorker>()
            .setInitialDelay(SOON_DELAY_SECONDS, TimeUnit.SECONDS)
            .setConstraints(wifiOnly)
            .build()
        manager.enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Queues a pass, after the one in progress if there is one: that may have missed the last change.
     * Returns once it is stored, so that the calling worker cannot end too early.
     */
    internal suspend fun startRun(context: Context) = ifLinked(context) { manager ->
        val request = OneTimeWorkRequestBuilder<PcSyncWorker>().setConstraints(wifiOnly).build()
        manager.enqueueUniqueWork(RUN, ExistingWorkPolicy.APPEND_OR_REPLACE, request).await()
    }

    fun ensurePeriodic(context: Context) = launchIfLinked(context) { manager ->
        val request = PeriodicWorkRequestBuilder<PcSyncWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(wifiOnly)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Also ends a pass in progress. */
    fun cancelAll(context: Context) {
        PcPassRunner.shared.cancel()
        guarded {
            val manager = WorkManager.getInstance(context)
            listOf(SOON, RUN, PERIODIC).forEach(manager::cancelUniqueWork)
        }
    }

    // The link is read from disk, so not on the caller's thread.
    private fun launchIfLinked(context: Context, schedule: suspend (WorkManager) -> Unit) {
        val app = context.applicationContext
        scope.launch { ifLinked(app, schedule) }
    }

    private suspend fun ifLinked(context: Context, schedule: suspend (WorkManager) -> Unit) = guarded {
        val link = AppPreferencesRepository(context).pcLinkFlow.first()
        if (link?.isActive == true) schedule(WorkManager.getInstance(context))
    }

    // WorkManager throws when it is not initialized. A sync that is not scheduled is not worth a crash.
    private inline fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PcSyncScheduler", "Not scheduled: ${e.javaClass.simpleName}")
        }
    }
}

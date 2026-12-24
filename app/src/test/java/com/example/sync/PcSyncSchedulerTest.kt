package com.example.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.example.data.AppPreferencesRepository
import com.example.data.PcLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcSyncSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val link = PcLink("PC", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L)

    @After
    fun tearDown() = runBlocking { prefs.setPcLink(null) }

    private fun work(name: String): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    private suspend fun await(name: String, condition: (List<WorkInfo>) -> Boolean) =
        withTimeout(10_000) { while (!condition(work(name))) delay(20) }

    @Test
    fun withoutWorkManager_nothingIsThrown() = runBlocking {
        prefs.setPcLink(link)
        val fields = listOf("sDelegatedInstance", "sDefaultInstance").map {
            WorkManagerImpl::class.java.getDeclaredField(it).apply { isAccessible = true }
        }
        val before = fields.map { it.get(null) }
        fields.forEach { it.set(null, null) }
        try {
            assertThrows(IllegalStateException::class.java) { WorkManager.getInstance(context) }
            PcSyncScheduler.requestSoon(context)
            PcSyncScheduler.ensurePeriodic(context)
            PcSyncScheduler.cancelAll(context)
            PcSyncScheduler.startRun(context)
            delay(300)
        } finally {
            fields.zip(before).forEach { (field, value) -> field.set(null, value) }
        }
    }

    @Test
    fun requests_followTheLink_andNeverTouchARun() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
        for (off in listOf(null, link.copy(enabled = false), link.copy(revoked = true))) {
            prefs.setPcLink(off)
            PcSyncScheduler.requestSoon(context)
            PcSyncScheduler.ensurePeriodic(context)
            PcSyncScheduler.startRun(context)
            delay(300)
            assertTrue((work("pc-sync-soon") + work("pc-sync-periodic") + work("pc-sync-run")).isEmpty())
        }

        prefs.setPcLink(link)
        PcSyncScheduler.requestSoon(context)
        await("pc-sync-soon") { it.size == 1 }
        val first = work("pc-sync-soon").single()
        assertEquals(5_000L, first.initialDelayMillis)
        assertEquals(NetworkType.UNMETERED, first.constraints.requiredNetworkType)

        PcSyncScheduler.startRun(context)
        val run = work("pc-sync-run").single()
        assertEquals(NetworkType.UNMETERED, run.constraints.requiredNetworkType)

        // A new change restarts the wait and leaves the run alone; its own run comes after it.
        PcSyncScheduler.requestSoon(context)
        await("pc-sync-soon") { infos -> infos.none { it.id == first.id } }
        PcSyncScheduler.startRun(context)
        val states = work("pc-sync-run").associate { it.id to it.state }
        assertEquals(WorkInfo.State.ENQUEUED, states[run.id])
        assertEquals(listOf(WorkInfo.State.BLOCKED), (states - run.id).values.toList())

        PcSyncScheduler.ensurePeriodic(context)
        await("pc-sync-periodic") { it.size == 1 }
        val periodic = work("pc-sync-periodic").single()
        assertEquals(15 * 60_000L, periodic.periodicityInfo!!.repeatIntervalMillis)

        PcSyncScheduler.cancelAll(context)
        for (name in listOf("pc-sync-soon", "pc-sync-run", "pc-sync-periodic")) {
            await(name) { infos -> infos.all { it.state == WorkInfo.State.CANCELLED } }
        }
    }
}

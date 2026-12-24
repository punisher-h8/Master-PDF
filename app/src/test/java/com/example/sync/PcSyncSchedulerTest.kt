package com.example.sync

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.InkStroke
import com.example.data.NormalizedPoint
import com.example.data.PcLink
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class PcSyncSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val link = PcLink("PC", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L)

    @After
    fun tearDown() = runBlocking {
        prefs.setPcLink(null)
        if (WorkManager.isInitialized()) {
            WorkManager.getInstance(context).cancelAllWork().result.get()
            WorkManager.getInstance(context).pruneWork().result.get()
        }
        Unit
    }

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
    fun triggerWorker_queuesTheRun() = runBlocking {
        initWorkManager()
        prefs.setPcLink(link)
        WorkManager.getInstance(context).cancelUniqueWork("pc-sync-run").result.get()
        val before = work("pc-sync-run").map { it.id }
        val worker = PcSyncTriggerWorker(context, workerParameters())
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(1, work("pc-sync-run").count { it.id !in before && it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun libraryChanges_requestASync_onlyWhenLinked() = runBlocking {
        initWorkManager()
        val database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        try {
            val repository = PdfRepository(context, database.pdfDao(), database.syncDao(), database.driveBackupDao())
            val source = File(context.cacheDir, "source.pdf").apply { writeText("%PDF1 x") }
            lateinit var doc: PdfDocumentEntity
            val changes = listOf<Pair<String, suspend () -> Unit>>(
                "insert" to { doc = repository.importExternalPdf(Uri.fromFile(source)).getOrThrow() },
                "stroke" to {
                    repository.savePageStrokes(
                        doc.id, 0, listOf(InkStroke(listOf(NormalizedPoint(0f, 0f)), 0, 0.01f, isHighlighter = false))
                    )
                },
                "erase" to { repository.savePageStrokes(doc.id, 0, emptyList()) },
                "rename" to { repository.renameDocument(doc.id, "New title") },
                "lock" to { doc = repository.lockDocumentWithPassword(doc, "secret").getOrThrow() },
                "unlock" to { repository.removeDocumentLock(doc) }
            )
            fun requests() = work("pc-sync-soon").map { it.id }.toSet()

            prefs.setPcLink(null)
            val before = requests()
            for ((_, change) in changes) change()
            delay(500)
            assertEquals(before, requests())

            prefs.setPcLink(link)
            for ((name, change) in changes) {
                val earlier = requests()
                change()
                withTimeoutOrNull(5_000) { while ((requests() - earlier).isEmpty()) delay(20) }
                assertTrue(name, (requests() - earlier).isNotEmpty())
            }
        } finally {
            database.close()
        }
    }

    private fun initWorkManager() {
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
    }

    private fun workerParameters(): WorkerParameters {
        val direct = Executor { it.run() }
        return WorkerParameters(
            UUID.randomUUID(), Data.EMPTY, emptyList(), WorkerParameters.RuntimeExtras(), 1, 0, direct,
            Dispatchers.IO, WorkManagerTaskExecutor(direct), Configuration.Builder().build().workerFactory,
            { _, _, _ -> throw UnsupportedOperationException() }, { _, _, _ -> throw UnsupportedOperationException() }
        )
    }

    @Test
    fun requests_followTheLink_andNeverTouchARun() = runBlocking {
        initWorkManager()
        val old = listOf("pc-sync-soon", "pc-sync-periodic", "pc-sync-run").flatMap(::work).map { it.id }.toSet()
        for (off in listOf(null, link.copy(enabled = false), link.copy(revoked = true))) {
            prefs.setPcLink(off)
            PcSyncScheduler.requestSoon(context)
            PcSyncScheduler.ensurePeriodic(context)
            PcSyncScheduler.startRun(context)
            delay(300)
            val all = work("pc-sync-soon") + work("pc-sync-periodic") + work("pc-sync-run")
            assertEquals(old, all.map { it.id }.toSet())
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

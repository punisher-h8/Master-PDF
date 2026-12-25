package com.example.drive

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfRepository
import com.example.sync.ShadowPdfReader
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class DriveBackupSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val names = listOf("drive-backup-soon", "drive-backup-run", "drive-backup-daily")
    private val manager get() = WorkManager.getInstance(context)

    /** Stays queued: no test has Wi-Fi. */
    class IdleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork() = Result.success()
    }

    @Before
    fun setUp() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
        DriveSession.source = { DriveAccount("alice", "alice@example.com") }
        prefs.clearDriveBackup("alice")
        prefs.clearDriveBackup("bob")
    }

    @After
    fun tearDown() {
        DriveSession.source = DriveSession::firebaseAccount
        manager.cancelAllWork().result.get()
        manager.pruneWork().result.get()
    }

    private fun work(name: String): List<WorkInfo> = manager.getWorkInfosForUniqueWork(name).get()
    private fun active(name: String) = work(name).filter { !it.state.isFinished }

    private suspend fun await(condition: () -> Boolean) = withTimeout(10_000) { while (!condition()) delay(20) }

    private suspend fun requestAll() {
        DriveBackupScheduler.requestSoon(context)
        DriveBackupScheduler.ensureDaily(context)
        DriveBackupScheduler.startRun(context)
        DriveBackupScheduler.runNow(context)
        delay(400)
    }

    @Test
    fun nothingIsScheduled_forGuests_orWhileSwitchedOff() = runBlocking {
        requestAll()
        prefs.setDriveBackupEnabled("alice", false)
        requestAll()
        prefs.setDriveBackupEnabled("alice", true)
        DriveSession.source = { null }
        requestAll()
        // Another user's switch does not count.
        DriveSession.source = { DriveAccount("bob", "bob@example.com") }
        requestAll()
        assertTrue(names.all { active(it).isEmpty() })
    }

    @Test
    fun aDeletion_isCarriedOut_evenWhileSwitchedOff() = runBlocking {
        val dao = FolioDatabase.getInstance(context).driveBackupDao()
        dao.queueDeletion("alice", "p1")
        try {
            DriveBackupScheduler.requestSoon(context)
            await { active("drive-backup-soon").size == 1 }
        } finally {
            dao.forget("alice", "p1")
        }
    }

    @Test
    fun changes_waitForAMoment_andForWifi_andQueueOneRun() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        DriveBackupScheduler.requestSoon(context)
        await { active("drive-backup-soon").size == 1 }
        val first = active("drive-backup-soon").single()
        assertEquals(NetworkType.UNMETERED, first.constraints.requiredNetworkType)
        assertTrue(first.initialDelayMillis > 0)

        DriveBackupScheduler.startRun(context)
        val run = active("drive-backup-run").single()
        assertEquals(NetworkType.UNMETERED, run.constraints.requiredNetworkType)

        // A new change restarts the wait only. The queued run will see it too.
        DriveBackupScheduler.requestSoon(context)
        await { active("drive-backup-soon").let { it.size == 1 && it.single().id != first.id } }
        DriveBackupScheduler.startRun(context)
        assertEquals(listOf(run.id), active("drive-backup-run").map { it.id })

        DriveBackupScheduler.ensureDaily(context)
        await { active("drive-backup-daily").size == 1 }
        assertEquals(24 * 60 * 60_000L, active("drive-backup-daily").single().periodicityInfo!!.repeatIntervalMillis)

        DriveBackupScheduler.cancelAll(context)
        await { names.all { active(it).isEmpty() } }
    }

    @Test
    fun aChangeDuringARun_queuesOneMore_andNeverStopsIt() {
        assertEquals(ExistingWorkPolicy.KEEP, DriveBackupScheduler.policyFor(listOf(WorkInfo.State.ENQUEUED), now = false))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, DriveBackupScheduler.policyFor(listOf(WorkInfo.State.RUNNING), now = false))
        val both = listOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
        assertEquals(ExistingWorkPolicy.KEEP, DriveBackupScheduler.policyFor(both, now = false))
        assertEquals(ExistingWorkPolicy.KEEP, DriveBackupScheduler.policyFor(both, now = true))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, DriveBackupScheduler.policyFor(listOf(WorkInfo.State.RUNNING), now = true))
        // The user does not wait for the backoff.
        assertEquals(ExistingWorkPolicy.REPLACE, DriveBackupScheduler.policyFor(listOf(WorkInfo.State.ENQUEUED), now = true))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, DriveBackupScheduler.policyFor(emptyList(), now = false))
    }

    @Test
    fun oldFirebaseUploads_areCancelledOnce() = runBlocking {
        prefs.resetOldUploadsCancelled()
        // WorkManager tags work with the name of its class.
        fun enqueue(name: String) = manager.enqueueUniqueWork(
            name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<IdleWorker>().addTag("com.example.cloud.CloudUploadWorker")
                .setInitialDelay(1, java.util.concurrent.TimeUnit.HOURS).build()
        ).result.get()
        enqueue("cloud-upload-p1")
        DriveBackupScheduler.cancelOldUploads(context)
        await { active("cloud-upload-p1").isEmpty() }
        enqueue("cloud-upload-p2")
        DriveBackupScheduler.cancelOldUploads(context)
        delay(200)
        assertEquals(1, active("cloud-upload-p2").size)
    }

    @Test
    fun linkingReplacingAndDeleting_askForABackup() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        val database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        try {
            val repository = PdfRepository(context, database.pdfDao(), database.syncDao(), database.driveBackupDao())
            val source = File(context.cacheDir, "source.pdf").apply { writeText("%PDF1 x") }
            val doc = repository.importExternalPdf(Uri.fromFile(source)).getOrThrow()
            var last = active("drive-backup-soon").map { it.id }
            suspend fun asked(change: suspend () -> Unit) {
                change()
                await { active("drive-backup-soon").map { it.id }.let { it.isNotEmpty() && it != last } }
                last = active("drive-backup-soon").map { it.id }
            }
            asked { repository.linkDriveBackup("alice", "p1", doc.id) }
            assertEquals(BackupState.PENDING, database.driveBackupDao().find("alice", "p1")!!.state)
            asked { repository.replaceDocumentFile(doc.id, File(context.cacheDir, "new.pdf").apply { writeText("%PDF2 y") }).getOrThrow() }
            asked { repository.lockDocumentWithPassword(doc, "secret").getOrThrow() }
            asked { repository.removeDocumentLock(doc) }
            // It has no project yet: the pass gives it one.
            asked { repository.importSyncedPdf(source, "From the PC", "pc-1", "sha").getOrThrow() }
            asked { repository.queueDriveDeletion("alice", "p1", BackupState.DELETE) }
            assertEquals(BackupState.DELETE, database.driveBackupDao().find("alice", "p1")!!.state)
        } finally {
            database.close()
        }
    }
}

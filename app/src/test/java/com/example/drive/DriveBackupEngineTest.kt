package com.example.drive

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.sync.RetryBackoff
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveBackupEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val alice = DriveAccount("alice", "alice@example.com")
    private val bob = DriveAccount("bob", "bob@example.com")
    private val drives = mapOf("alice" to FakeDrive(), "bob" to FakeDrive())
    private val drive = drives.getValue("alice")
    private var account: DriveAccount? = alice
    private var owns: suspend (String, String) -> Boolean = { uid, _ -> uid == "alice" }
    private lateinit var database: FolioDatabase
    private lateinit var engine: DriveBackupEngine

    private val dao get() = database.driveBackupDao()

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        engine = DriveBackupEngine(
            database.pdfDao(), dao, prefs,
            clientFor = { drives.getValue(it.uid) },
            currentAccount = { account },
            ownsProject = { uid, project -> owns(uid, project) },
            backoff = RetryBackoff { 0L }
        )
        prefs.clearDriveBackup("alice")
        prefs.clearDriveBackup("bob")
        prefs.setDriveBackupEnabled("alice", true)
    }

    @After
    fun tearDown() = database.close()

    private suspend fun addDocument(
        project: String?, text: String = "%PDF1 $project", locked: Boolean = false, claimedBy: String? = "alice"
    ): PdfDocumentEntity {
        val file = folder.newFile().apply { writeText(text) }
        val doc = PdfDocumentEntity(
            title = "Secret title", uriString = file.path, isLocalFile = true, fileSizeBytes = file.length(),
            pageCount = 1, cloudProjectId = project, isLocked = locked, protectedExportPath = "/nowhere".takeIf { locked }
        )
        val id = database.pdfDao().insertDocument(doc)
        if (project != null && claimedBy != null) dao.claim(claimedBy, project, id)
        return doc.copy(id = id)
    }

    private fun change(doc: PdfDocumentEntity, text: String) = File(doc.uriString).run {
        val before = lastModified()
        writeText(text)
        setLastModified(before + 5_000)
    }

    private suspend fun state(project: String, uid: String = "alice") = dao.find(uid, project)?.state
    private suspend fun problem(uid: String = "alice") = prefs.driveBackupFlow(uid).first().problem

    @Test
    fun newDocuments_areUploaded_onceOnly() = runBlocking {
        addDocument("p1")
        addDocument("p2", "locked original", locked = true)
        addDocument(null)
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals("%PDF1 p1", drive.text("p1"))
        // The original, not the protected copy.
        assertEquals("locked original", drive.text("p2"))
        assertEquals(2, drive.uploads.size)
        assertEquals(BackupState.DONE, state("p1"))
        assertNotNull(prefs.driveBackupFlow("alice").first().lastBackupAt)

        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(2, drive.uploads.size)
    }

    @Test
    fun aChangedFile_updatesTheSameDriveFile() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        val id = drive.files.keys.single()
        change(doc, "%PDF1 changed")
        engine.runOnce()
        assertEquals(id, drive.uploads.last().existingId)
        assertEquals(id, drive.files.keys.single())
        assertEquals("%PDF1 changed", drive.text("p1"))
    }

    @Test
    fun duplicatesInDrive_leaveTheNewest() = runBlocking {
        drive.put("p1", "older")
        val newest = drive.put("p1", "newer")
        addDocument("p1")
        engine.runOnce()
        assertEquals(newest.id, drive.files.keys.single())
        assertEquals("%PDF1 p1", drive.text("p1"))
    }

    @Test
    fun aFileThatIsAlreadyThere_isNotSentAgain() = runBlocking {
        drive.put("p1", "%PDF1 p1")
        addDocument("p1")
        engine.runOnce()
        assertTrue(drive.uploads.isEmpty())
        assertEquals(BackupState.DONE, state("p1"))
    }

    @Test
    fun whenSwitchedOff_nothingIsUploadedOrDeleted_exceptDeletedDocuments() = runBlocking {
        val doc = addDocument("p1")
        addDocument("p2")
        engine.runOnce()
        prefs.setDriveBackupEnabled("alice", false)
        change(doc, "%PDF1 changed")
        engine.runOnce()
        assertEquals(2, drive.files.size)
        assertEquals(2, drive.uploads.size)

        dao.queueDeletion("alice", "p2")
        engine.runOnce()
        assertEquals("%PDF1 p1", drive.text("p1"))
        assertEquals(1, drive.files.size)
        assertNull(state("p2"))
        assertNull(problem())
    }

    @Test
    fun aDeletionOffline_happensLater() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        dao.queueDeletion("alice", "p1")
        drive.down = offline
        assertEquals(PassResult.RETRY, engine.runOnce())
        assertEquals(BackupState.DELETE, state("p1"))
        drive.down = null
        assertEquals(PassResult.DONE, engine.runOnce())
        assertTrue(drive.files.isEmpty())
        assertNull(state("p1"))
    }

    @Test
    fun aDocumentDeletedDuringItsUpload_doesNotStayInDrive() = runBlocking {
        val doc = addDocument("p1")
        drive.beforeUpload = {
            dao.queueDeletion("alice", "p1")
            database.pdfDao().deleteDocumentById(doc.id)
        }
        engine.runOnce()
        assertEquals(BackupState.DELETE, state("p1"))
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun aMissingLocalFile_neverDeletesTheBackup() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        File(doc.uriString).delete()
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals("%PDF1 p1", drive.text("p1"))
        assertTrue(drive.deleted.isEmpty())
    }

    @Test
    fun users_neverSeeEachOther() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        account = bob
        prefs.setDriveBackupEnabled("bob", true)
        addDocument("p2", claimedBy = "bob")
        engine.runOnce()
        assertEquals("%PDF1 p2", drives.getValue("bob").text("p2"))
        assertEquals(1, drives.getValue("bob").files.size)
        assertEquals(1, drive.files.size)
        assertEquals(BackupState.DONE, state("p1"))
        assertNull(dao.find("bob", "p1"))
    }

    @Test
    fun documentsFromBeforeTheUpdate_goOnlyToTheirOwner() = runBlocking {
        addDocument("p1", claimedBy = null)
        account = bob
        prefs.setDriveBackupEnabled("bob", true)
        engine.runOnce()
        assertTrue(drives.getValue("bob").files.isEmpty())
        account = alice
        engine.runOnce()
        assertEquals("%PDF1 p1", drive.text("p1"))
    }

    @Test
    fun anOwnerThatCannotBeAsked_holdsUpNothingElse() = runBlocking {
        addDocument("p1", claimedBy = null)
        addDocument("p2")
        owns = { _, _ -> throw IOException("Firestore is offline") }
        assertEquals(PassResult.RETRY, engine.runOnce())
        assertEquals("%PDF1 p2", drive.text("p2"))
        assertNull(state("p1"))
    }

    @Test
    fun missingPermission_isAState_notARetry() = runBlocking {
        addDocument("p1")
        drive.down = DrivePermissionException()
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(DriveProblem.NEEDS_PERMISSION, problem())
        assertEquals(BackupState.PENDING, state("p1"))
        assertNull(prefs.driveBackupFlow("alice").first().lastBackupAt)
        drive.down = null
        engine.runOnce()
        assertNull(problem())
    }

    @Test
    fun aFullDrive_isAState_notARetry() = runBlocking {
        addDocument("p1")
        addDocument("p2")
        drive.beforeUpload = { throw DriveFullException() }
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(DriveProblem.DRIVE_FULL, problem())
        assertEquals(1, drive.uploads.size)
    }

    @Test
    fun networkErrors_serverErrorsAndRateLimits_areRetried() = runBlocking {
        addDocument("p1")
        for (error in listOf(offline, DriveTransientException(503), DriveTransientException(429))) {
            drive.beforeUpload = { throw error }
            assertEquals(PassResult.RETRY, engine.runOnce())
            assertEquals(DriveProblem.OFFLINE, problem())
        }
    }

    @Test
    fun oneDamagedUpload_doesNotHoldUpTheRest_norRepeatInEveryPass() = runBlocking {
        val doc = addDocument("p1")
        addDocument("p2")
        drive.beforeUpload = { if (it == "p1") throw DriveChecksumException() }
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(DriveProblem.FAILED, problem())
        assertEquals(BackupState.PENDING, state("p1"))
        assertEquals(BackupState.DONE, state("p2"))

        engine.runOnce()
        assertEquals(1, drive.uploads.count { it.projectId == "p1" })
        assertEquals(DriveProblem.FAILED, problem())

        // A new version, or the user asking, tries again.
        drive.beforeUpload = {}
        engine.forgetFailures()
        engine.runOnce()
        assertEquals("%PDF1 p1", drive.text("p1"))
        assertNull(problem())
        assertTrue(File(doc.uriString).exists())
    }

    @Test
    fun filesThatAreTooLarge_areSkipped() = runBlocking {
        val doc = addDocument("p1")
        RandomAccessFile(doc.uriString, "rw").use { it.setLength(MAX_BACKUP_BYTES + 1) }
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(BackupState.SKIPPED, state("p1"))
        assertTrue(drive.uploads.isEmpty())
        change(doc, "%PDF1 small")
        engine.runOnce()
        assertEquals("%PDF1 small", drive.text("p1"))
    }

    @Test
    fun signingOutOrChangingTheUserDuringAPass_endsIt() = runBlocking {
        addDocument("p1")
        addDocument("p2")
        drive.beforeUpload = { account = bob }
        engine.runOnce()
        assertEquals(1, drive.uploads.size)
        assertTrue(drives.getValue("bob").files.isEmpty())
        assertEquals(0, drives.getValue("bob").lists)
        // Not everything was looked at, so this was no complete backup.
        assertNull(prefs.driveBackupFlow("alice").first().lastBackupAt)

        account = null
        engine.runOnce()
        assertEquals(1, drive.uploads.size)
    }

    @Test
    fun signingOutDuringAnUpload_isNoProblemOfTheBackup() = runBlocking {
        addDocument("p1")
        drive.beforeUpload = {
            account = null
            throw DriveSignedOutException()
        }
        assertEquals(PassResult.DONE, engine.runOnce())
        assertNull(problem())
    }

    @Test
    fun switchingOffDuringAPass_endsIt() = runBlocking {
        addDocument("p1")
        addDocument("p2")
        drive.beforeUpload = { prefs.setDriveBackupEnabled("alice", false) }
        engine.runOnce()
        assertEquals(1, drive.uploads.size)
    }

    @Test
    fun aCancelledPass_leavesTheRestWaiting() = runBlocking {
        addDocument("p1")
        val started = CompletableDeferred<Unit>()
        drive.beforeUpload = { started.complete(Unit); awaitCancellation() }
        val pass = launch { engine.runOnce() }
        started.await()
        assertTrue(engine.running.value)
        pass.cancelAndJoin()
        assertFalse(engine.running.value)
        assertEquals(BackupState.PENDING, state("p1"))
        drive.beforeUpload = {}
        engine.runOnce()
        assertEquals(BackupState.DONE, state("p1"))
    }

    @Test
    fun aFileChangedDuringItsUpload_isNotCalledBackedUp() = runBlocking {
        val doc = addDocument("p1")
        drive.beforeUpload = { change(doc, "%PDF1 changed meanwhile") }
        engine.runOnce()
        assertEquals(BackupState.PENDING, state("p1"))
        drive.beforeUpload = {}
        engine.runOnce()
        assertEquals("%PDF1 changed meanwhile", drive.text("p1"))
        assertEquals(BackupState.DONE, state("p1"))
    }

    @Test
    fun aBackupThatIsGoneFromDrive_isMadeAgain_unlessTheProjectWasDeletedElsewhere() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        drive.files.clear()
        engine.runOnce()
        assertEquals("%PDF1 p1", drive.text("p1"))

        drive.files.clear()
        owns = { _, _ -> false }
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
        assertNull(state("p1"))
    }

    @Test
    fun twoDocumentsOfOneProject_doNotTakeTurns() = runBlocking {
        addDocument("p1", "%PDF1 first")
        addDocument("p1", "%PDF1 rewritten")
        engine.runOnce()
        engine.runOnce()
        assertEquals("%PDF1 rewritten", drive.text("p1"))
        assertEquals(1, drive.uploads.size)
    }
}

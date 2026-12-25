package com.example.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudDocuments
import com.example.cloud.FakeProjectStore
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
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
import org.junit.Assert.assertNotEquals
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
    private val store = FakeProjectStore()
    private lateinit var cloud: CloudDocuments
    private lateinit var database: FolioDatabase
    private lateinit var engine: DriveBackupEngine

    private val dao get() = database.driveBackupDao()

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        val repository = PdfRepository(context, database.pdfDao(), database.syncDao(), dao)
        cloud = CloudDocuments(repository, database.pdfDao(), dao, prefs, store)
        engine = DriveBackupEngine(
            database.pdfDao(), dao, prefs,
            clientFor = { drives.getValue(it.uid) },
            currentAccount = { account },
            cloud = cloud,
            backoff = RetryBackoff { 0L }
        )
        prefs.clearDriveBackup("alice")
        prefs.clearDriveBackup("bob")
        prefs.setDriveBackupEnabled("alice", true)
    }

    @After
    fun tearDown() = database.close()

    private suspend fun addDocument(
        project: String?, text: String = "%PDF1 $project", locked: Boolean = false, claimedBy: String? = "alice",
        type: String = "IMPORTED", projectType: String = type, body: String? = null, title: String = "Secret title"
    ): PdfDocumentEntity {
        if (project != null) store.projects[(claimedBy ?: "alice") to project] = projectType
        val file = folder.newFile().apply { writeText(text) }
        val doc = PdfDocumentEntity(
            title = title, sourceType = type, editableBody = body, uriString = file.path, isLocalFile = true, fileSizeBytes = file.length(),
            pageCount = 1, cloudProjectId = project, isLocked = locked, lockHash = LOCK.takeIf { locked },
            protectedExportPath = "/nowhere".takeIf { locked }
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
    fun aDuplicateInDrive_isOnlyDeleted_ifItHoldsTheSame() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        // Another upload of the same, and a different version from before.
        val other = drive.put("p1", "something else")
        val copy = drive.put("p1", "%PDF1 p1")
        change(doc, "%PDF1 changed")
        engine.runOnce()
        assertEquals(setOf("something else", "%PDF1 changed"), drive.all("p1").toSet())
        assertTrue(other.id in drive.files.keys)
        assertEquals(2, drive.files.size)
        assertTrue(copy.id in drive.files.keys)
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
        store.down = IOException("Firestore is offline")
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
        store.projects.clear()
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
        assertEquals(BackupState.GONE, state("p1"))
        // It is not asked about again and again.
        val questions = store.questions
        engine.runOnce()
        assertEquals(questions, store.questions)
        assertEquals("%PDF1 p1", File(database.pdfDao().getDocumentByCloudId("p1")!!.uriString).readText())
    }

    // Never over a version that this phone did not confirm

    @Test
    fun aVersionFromAnotherPhone_isNotOverwritten_whenBothChanged() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        drive.files.clear()
        drive.put("p1", "%PDF1 from the other phone")
        change(doc, "%PDF1 changed here")
        engine.runOnce()
        assertEquals("%PDF1 from the other phone", drive.text("p1"))
        // The local one lives on as a project of its own.
        val own = database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId!!
        assertNotEquals("p1", own)
        assertEquals("%PDF1 changed here", drive.text(own))
        assertEquals(BackupState.DONE, state(own))
        assertNull(state("p1"))
        assertTrue("alice" to own in store.projects)
        assertTrue("alice" to "p1" in store.projects)
        assertTrue(drive.deleted.isEmpty())
    }

    @Test
    fun aDocumentThatWasNeverConfirmed_doesNotOverwriteWhatIsThere() = runBlocking {
        drive.put("p1", "%PDF1 the real one")
        val doc = addDocument("p1", "%PDF1 something else", claimedBy = null)
        engine.runOnce()
        assertEquals("%PDF1 the real one", drive.text("p1"))
        assertEquals("%PDF1 something else", drive.text(database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId!!))
    }

    @Test
    fun aStaleCopy_isLeftAlone_andSoIsDrive() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        drive.files.clear()
        drive.put("p1", "%PDF1 newer, from the other phone")
        engine.runOnce()
        engine.runOnce()
        assertEquals(BackupState.CONFLICT, state("p1"))
        assertEquals("%PDF1 newer, from the other phone", drive.text("p1"))
        assertEquals("p1", database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId)
        assertEquals(1, drive.uploads.size)
        // Only the time of the file changed, not the file.
        File(doc.uriString).setLastModified(1_000_000)
        engine.runOnce()
        assertEquals(BackupState.CONFLICT, state("p1"))
        assertEquals(1, drive.uploads.size)
        // The other phone went back to it.
        drive.files.clear()
        drive.put("p1", "%PDF1 p1")
        engine.runOnce()
        assertEquals(BackupState.DONE, state("p1"))
    }

    @Test
    fun driveIsAskedAgain_rightBeforeTheUpload() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        change(doc, "%PDF1 changed here")
        var first = true
        drive.afterList = {
            if (first) {
                first = false
                drive.files.clear()
                drive.put("p1", "%PDF1 from the other phone")
            }
        }
        engine.runOnce()
        assertEquals("%PDF1 from the other phone", drive.text("p1"))
    }

    @Test
    fun theFakeTextPdfsOfOldVersions_areNeverBackedUp() = runBlocking {
        drive.put("p1", "%PDF1 the real one")
        addDocument("p1", claimedBy = null, type = "CREATED", projectType = "SCANNED", body = "text found by OCR")
        addDocument(
            "p2", claimedBy = null, type = "CREATED",
            body = "Project restored from Master PDF Cloud\n\nTitle: x\nSource: CREATED\nOriginal Pages: 3"
        )
        val real = addDocument("p3", claimedBy = null, type = "CREATED", body = "my own text")
        engine.runOnce()
        assertEquals("%PDF1 the real one", drive.text("p1"))
        assertNull(state("p1"))
        assertNull(state("p2"))
        assertEquals(listOf("p3"), drive.uploads.map { it.projectId })
        assertEquals(real.id, dao.find("alice", "p3")!!.documentId)
    }

    @Test
    fun twoPhones_neverLoseAVersion() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        val seen = mutableSetOf("%PDF1 p1")
        for (round in 1..3) {
            // The other phone updates in place.
            val file = drive.files.values.first { it.first.name == "p1.pdf" }.first
            drive.files.remove(file.id)
            drive.put("p1", "%PDF1 theirs $round")
            change(doc, "%PDF1 ours $round")
            engine.runOnce()
            seen += "%PDF1 ours $round"
            assertTrue(drive.files.values.any { it.second.decodeToString() == "%PDF1 theirs $round" })
            assertTrue(drive.files.values.any { it.second.decodeToString() == "%PDF1 ours $round" })
        }
    }

    // Documents that share a project

    @Test
    fun aRewrittenDraft_keepsItsProject_andTheEarlierPdfGetsItsOwn() = runBlocking {
        val first = addDocument("p1", "%PDF1 first")
        engine.runOnce()
        val second = addDocument("p1", "%PDF1 rewritten")
        engine.runOnce()
        engine.runOnce()
        assertEquals("%PDF1 rewritten", drive.text("p1"))
        assertEquals("p1", database.pdfDao().getDocumentById(second.id)!!.cloudProjectId)
        val own = database.pdfDao().getDocumentById(first.id)!!.cloudProjectId!!
        assertNotEquals("p1", own)
        assertEquals("%PDF1 first", drive.text(own))
        assertEquals(3, drive.uploads.size)
    }

    @Test
    fun aRewrittenDraft_waits_untilTheEarlierPdfHasAPlace() = runBlocking {
        addDocument("p1", "%PDF1 first", title = "first")
        engine.runOnce()
        addDocument("p1", "%PDF1 rewritten")
        store.refused += "first"
        engine.runOnce()
        assertEquals("%PDF1 first", drive.text("p1"))
        assertEquals(DriveProblem.FAILED, problem())
    }

    @Test
    fun aDocumentWhoseRowPointsToADeletedOne_takesItsPlace() = runBlocking {
        val first = addDocument("p1", "%PDF1 first", claimedBy = null)
        dao.claim("alice", "p1", 999)
        engine.runOnce()
        assertEquals(first.id, dao.find("alice", "p1")!!.documentId)
        assertEquals("%PDF1 first", drive.text("p1"))
    }

    // Linking

    @Test
    fun documentsWithoutAProject_areLinkedFirst() = runBlocking {
        val doc = addDocument(null, "%PDF1 new")
        engine.runOnce()
        val id = database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId!!
        assertEquals("%PDF1 new", drive.text(id))
        assertEquals("IMPORTED", store.projects["alice" to id])
    }

    @Test
    fun aDocumentThatCannotBeLinked_isAProblem_butHoldsUpNothing() = runBlocking {
        addDocument(null, "%PDF1 refused", title = "refused")
        addDocument("p2")
        store.refused += "refused"
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals("%PDF1 p2", drive.text("p2"))
        assertEquals(DriveProblem.FAILED, problem())

        store.refused.clear()
        store.down = IOException("offline")
        assertEquals(PassResult.RETRY, engine.runOnce())
        assertEquals(DriveProblem.OFFLINE, problem())
    }

    // Order, deletions and locks

    @Test
    fun theSmallestFile_goesFirst() = runBlocking {
        addDocument("p1", "%PDF1 " + "x".repeat(500))
        addDocument("p2", "%PDF1 x")
        addDocument("p3", "%PDF1 " + "x".repeat(50))
        engine.runOnce()
        assertEquals(listOf("p2", "p3", "p1"), drive.uploads.map { it.projectId })
    }

    @Test
    fun aRefusedDeletion_doesNotEndThePass() = runBlocking {
        addDocument("p1")
        addDocument("p2")
        engine.runOnce()
        drive.undeletable += drive.files.values.first { it.first.name == "p1.pdf" }.first.id
        dao.queueDeletion("alice", "p1")
        dao.queueDeletion("alice", "p2")
        addDocument("p3")
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(BackupState.DELETE, state("p1"))
        assertNull(state("p2"))
        assertEquals("%PDF1 p3", drive.text("p3"))
        assertEquals(DriveProblem.FAILED, problem())
        drive.undeletable.clear()
        engine.runOnce()
        assertNull(state("p1"))
        assertNull(problem())
    }

    @Test
    fun aDeletionOfSomeoneWhoNeverUsedDrive_isForgotten() = runBlocking {
        prefs.clearDriveBackup("alice")
        dao.queueDeletion("alice", "p1")
        val screen = PendingIntent.getActivity(context, 0, Intent("consent"), PendingIntent.FLAG_IMMUTABLE)
        // The account may only be missing for now: that says nothing.
        drive.down = DrivePermissionException()
        engine.runOnce()
        assertEquals(BackupState.DELETE, state("p1"))
        // Google would have to ask, so the app never had access and no phone made a backup.
        drive.down = DrivePermissionException(screen)
        engine.runOnce()
        assertNull(state("p1"))
    }

    @Test
    fun aLock_isNotedInDrive_withoutSendingTheFileAgain() = runBlocking {
        val doc = addDocument("p1", locked = true)
        engine.runOnce()
        fun lock() = drive.files.values.single().first.lockHash
        assertEquals(LOCK, lock())
        database.pdfDao().updateDocumentLock(doc.id, false, null, null)
        engine.runOnce()
        assertNull(lock())
        assertEquals(1, drive.uploads.size)
        // Another phone's lock is not undone by one that changed nothing.
        val id = drive.files.keys.single()
        drive.setLock(id, "theirs")
        engine.runOnce()
        assertEquals("theirs", lock())
    }

    @Test
    fun aFileChangedWhileItsUploadIsBeingNoted_isUploadedAgain() = runBlocking {
        val doc = addDocument("p1")
        drive.beforeUpload = { change(doc, "%PDF1 changed meanwhile") }
        engine.runOnce()
        assertEquals(BackupState.PENDING, state("p1"))
        // What did arrive is known, so the next pass may replace it.
        assertNotNull(dao.find("alice", "p1")!!.confirmedMd5)
        drive.beforeUpload = {}
        engine.runOnce()
        assertEquals(BackupState.DONE, state("p1"))
        assertEquals("%PDF1 changed meanwhile", drive.text("p1"))
        assertEquals("p1", database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId)
    }

    // Deleting a document

    private suspend fun delete(doc: PdfDocumentEntity) = cloud.deleteDocument("alice", database.pdfDao().getDocumentById(doc.id)!!)

    @Test
    fun aDeletedDocument_takesItsBackupAndProjectAlong() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        delete(doc)
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
        assertTrue(store.projects.isEmpty())
        assertNull(state("p1"))
    }

    @Test
    fun aNewerVersionInDrive_survivesTheDeletionOfTheOldCopy() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        drive.files.clear()
        drive.put("p1", "%PDF1 newer")
        engine.runOnce()
        assertEquals(BackupState.CONFLICT, state("p1"))
        delete(doc)
        engine.runOnce()
        assertEquals("%PDF1 newer", drive.text("p1"))
        assertTrue("alice" to "p1" in store.projects)
    }

    @Test
    fun aVersionThatCameAfterTheDeletionWasQueued_survivesIt() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        delete(doc) // Offline.
        drive.files.clear()
        drive.put("p1", "%PDF1 newer")
        engine.runOnce()
        assertEquals("%PDF1 newer", drive.text("p1"))
        assertTrue("alice" to "p1" in store.projects)
        assertNull(state("p1"))
    }

    @Test
    fun aVersionUploadedDuringThePass_survivesTheDeletionToo() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        delete(doc)
        var first = true
        drive.afterList = {
            if (first) {
                first = false
                drive.put("p1", "%PDF1 newer")
            }
        }
        engine.runOnce()
        assertTrue("%PDF1 newer" in drive.all("p1"))
        assertTrue("alice" to "p1" in store.projects)
    }

    @Test
    fun aProjectDeletedFromTheCloudList_goesWithEveryVersion() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        drive.put("p1", "%PDF1 newer")
        cloud.deleteProject("alice", "p1")
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun aProjectThatCannotBeDeletedYet_isTriedAgain() = runBlocking {
        val doc = addDocument("p1")
        engine.runOnce()
        delete(doc)
        store.down = IOException("offline")
        assertEquals(PassResult.RETRY, engine.runOnce())
        store.down = null
        engine.runOnce()
        assertTrue(store.projects.isEmpty())
        assertNull(state("p1"))
    }

    @Test
    fun aBackupWhoseProjectIsGone_isMarked_andStaysMarked() = runBlocking {
        val doc = addDocument("p1")
        addDocument("p2")
        engine.runOnce()
        // Not in a list, but the cloud still has it, or does not answer.
        engine.checkProjects(alice, setOf("p2"))
        assertEquals(BackupState.DONE, state("p1"))
        store.projects.remove("alice" to "p1")
        store.down = IOException("offline")
        engine.checkProjects(alice, setOf("p2"))
        assertEquals(BackupState.DONE, state("p1"))
        store.down = null
        engine.checkProjects(alice, setOf("p2"))
        assertEquals(BackupState.GONE, state("p1"))
        assertEquals(BackupState.DONE, state("p2"))

        // Its file is still in Drive. That does not make it a backup again, and changes are not sent.
        change(doc, "%PDF1 changed")
        engine.runOnce()
        assertEquals(BackupState.GONE, state("p1"))
        assertEquals("%PDF1 p1", drive.text("p1"))
        assertEquals(2, drive.uploads.size)

        // The project is back.
        store.projects["alice" to "p1"] = "IMPORTED"
        engine.checkProjects(alice, setOf("p1", "p2"))
        engine.runOnce()
        assertEquals(BackupState.DONE, state("p1"))
        assertEquals("%PDF1 changed", drive.text("p1"))
    }

    @Test
    fun theProjectsOfAnotherUser_areNotJudged() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        store.projects.clear()
        account = bob
        engine.checkProjects(alice, emptySet())
        engine.checkProjects(bob, emptySet())
        assertEquals(BackupState.DONE, state("p1"))
    }

    // One document must not stop the others

    @Test
    fun aProjectThatMayNotBeRead_failsAlone_andNotSilently() = runBlocking {
        addDocument("p1")
        engine.runOnce()
        drive.files.clear()
        store.unreadable += "p1"
        addDocument("p2")
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(DriveProblem.FAILED, problem())
        assertEquals("%PDF1 p2", drive.text("p2"))
    }

    @Test
    fun firestoreFailingForOneDocument_affectsOnlyThatOne() = runBlocking {
        drive.put("p1", "%PDF1 the real one")
        addDocument("p1", "%PDF1 x", title = "unlucky") // Needs a project of its own.
        store.unreachable += "unlucky"
        addDocument("p2", "%PDF1 longer, so it comes later")
        addDocument("p3")
        engine.runOnce()
        assertEquals(PassResult.RETRY, engine.runOnce())
        assertEquals("%PDF1 longer, so it comes later", drive.text("p2"))
        assertEquals("%PDF1 p3", drive.text("p3"))
        assertEquals("%PDF1 the real one", drive.text("p1"))
        assertEquals(DriveProblem.OFFLINE, problem())
        store.unreachable.clear()
        engine.runOnce()
        assertNull(problem())
    }

    @Test
    fun withoutAnyFirestore_thePassDoesNotAskForEveryDocument() = runBlocking {
        repeat(20) { addDocument(null, "%PDF1 $it") }
        var asked = 0
        store.onSave = { asked++; throw IOException("offline") }
        engine.runOnce()
        assertTrue("$asked", asked in 1..5)
    }

    @Test
    fun anUnexpectedError_isAProblem_notASuccess() = runBlocking {
        addDocument("p1")
        drive.beforeUpload = { throw IllegalStateException("bug") }
        assertEquals(PassResult.DONE, engine.runOnce())
        assertEquals(DriveProblem.FAILED, problem())
        assertNull(prefs.driveBackupFlow("alice").first().lastBackupAt)
    }

    @Test
    fun aDocumentWhoseProjectIsNotInTheAccount_isNotUploaded() = runBlocking {
        addDocument("p1", claimedBy = null)
        store.projects.clear()
        engine.runOnce()
        assertTrue(drive.files.isEmpty())
        assertNull(state("p1"))
    }

    @Test
    fun aDocumentOfAnotherUser_isNeverLinkedOrUploaded() = runBlocking {
        val doc = addDocument(null, "%PDF1 of alice")
        store.down = IOException("offline")
        engine.runOnce()
        account = bob
        store.down = null
        prefs.setDriveBackupEnabled("bob", true)
        engine.runOnce()
        assertTrue(drives.getValue("bob").files.isEmpty())
        assertNull(database.pdfDao().getDocumentById(doc.id)!!.cloudProjectId)
        assertNull(problem("bob"))
        account = alice
        engine.runOnce()
        assertEquals("%PDF1 of alice", drive.files.values.single().second.decodeToString())
    }

    @Test
    fun aScansTextRewrittenOffline_becomesADocumentOfItsOwn() = runBlocking {
        drive.put("p1", "%PDF1 the scan")
        val text = addDocument("p1", "%PDF1 my text", claimedBy = null, type = "CREATED", projectType = "SCANNED", body = "my text")
        store.down = IOException("offline")
        runCatching { cloud.sync("alice", text) }
        store.down = null
        engine.runOnce()
        assertEquals("%PDF1 the scan", drive.text("p1"))
        assertEquals("%PDF1 my text", drive.text(database.pdfDao().getDocumentById(text.id)!!.cloudProjectId!!))
        assertNull(state("p1"))
    }

    // What Drive really stored

    @Test
    fun aLockThatDriveDidNotStore_isCorrectedByTheNextPass() = runBlocking {
        addDocument("p1", locked = true)
        drive.storesLock = { "from an upload that began earlier" }
        engine.runOnce()
        assertEquals("from an upload that began earlier", dao.find("alice", "p1")!!.lockHash)
        engine.runOnce()
        assertEquals(LOCK, drive.files.values.single().first.lockHash)
        assertEquals(LOCK, dao.find("alice", "p1")!!.lockHash)
        assertEquals(1, drive.uploads.size)
    }

    @Test
    fun aFileThatChangesBeforeItIsSent_isReadAgainInTheSamePass() = runBlocking {
        val doc = addDocument("p1")
        var first = true
        drive.beforeUpload = {
            if (first) {
                first = false
                change(doc, "%PDF1 changed")
                throw DriveFileChangedException()
            }
        }
        engine.runOnce()
        assertEquals("%PDF1 changed", drive.text("p1"))
        assertEquals(BackupState.DONE, state("p1"))
    }

    private companion object {
        val LOCK = "a".repeat(32) + ":" + "b".repeat(64)
    }
}

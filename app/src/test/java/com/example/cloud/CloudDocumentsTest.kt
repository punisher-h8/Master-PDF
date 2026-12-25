package com.example.cloud

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.InkStroke
import com.example.data.NormalizedPoint
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.drive.BackupState
import com.example.drive.DriveAccount
import com.example.drive.DriveSession
import com.example.drive.unlinkedKey
import com.example.sync.ShadowPdfReader
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class CloudDocumentsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val store = FakeProjectStore()
    private lateinit var database: FolioDatabase
    private lateinit var repository: PdfRepository
    private lateinit var cloud: CloudDocuments
    private val dao get() = database.pdfDao()
    private val driveDao get() = database.driveBackupDao()

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        repository = PdfRepository(context, dao, database.syncDao(), driveDao)
        cloud = CloudDocuments(repository, dao, driveDao, prefs, store)
        prefs.clearDriveBackup("alice")
        prefs.setDriveBackupEnabled("alice", true)
    }

    @After
    fun tearDown() = database.close()

    private suspend fun add(
        project: String?, claim: Boolean = project != null, type: String = "IMPORTED", projectType: String = type,
        body: String? = null
    ): PdfDocumentEntity {
        val file = folder.newFile().apply { writeText("%PDF1") }
        val doc = PdfDocumentEntity(
            title = "t", uriString = file.path, isLocalFile = true, fileSizeBytes = 5, pageCount = 1,
            cloudProjectId = project, sourceType = type, editableBody = body
        )
        val id = dao.insertDocument(doc)
        if (project != null) store.projects["alice" to project] = projectType
        if (claim) driveDao.claim("alice", project!!, id)
        return doc.copy(id = id)
    }

    private suspend fun row(project: String) = driveDao.find("alice", project)
    private suspend fun exists(doc: PdfDocumentEntity) = dao.getDocumentById(doc.id) != null

    @Test
    fun deletingADocument_deletesItsProject_onceDriveWasCompared() = runBlocking {
        val doc = add("p1")
        driveDao.confirm("alice", "p1", "f", "drive", "md5", null)
        cloud.deleteDocument("alice", doc)
        assertFalse(exists(doc))
        assertEquals(BackupState.DELETE_DOCUMENT, row("p1")!!.state)
        // Drive may hold a newer version, and then the project stays.
        assertTrue("alice" to "p1" in store.projects)
    }

    @Test
    fun deletingACopyThatDiffersFromDrive_keepsTheProjectAndTheVersionThere() = runBlocking {
        val doc = add("p1")
        driveDao.confirm("alice", "p1", "f", "drive", "md5", null, BackupState.CONFLICT)
        cloud.deleteDocument("alice", doc)
        assertFalse(exists(doc))
        assertNull(row("p1"))
        assertTrue("alice" to "p1" in store.projects)
    }

    @Test
    fun aCloudThatRefuses_neverBreaksADeletion() = runBlocking {
        val claimed = add("p1")
        val legacy = add("p2", claim = false, type = "CREATED")
        store.unreadable += "p2"
        cloud.deleteDocument("alice", claimed)
        cloud.deleteDocument("alice", legacy)
        val project = add("p3")
        store.down = CloudRefusedException()
        cloud.deleteProject("alice", "p3")
        store.down = IOException("offline")
        cloud.deleteProject("alice", "p4")
        prefs.clearDriveBackup("alice")
        val never = add("p5")
        cloud.deleteDocument("alice", never)
        assertTrue(listOf(claimed, legacy, project, never).none { exists(it) })
    }

    @Test
    fun aDocumentDeletedMeanwhile_isNotLinked_andLeavesNoProject() = runBlocking {
        val gone = add(null)
        repository.deleteDocument(gone)
        cloud.sync("alice", gone)
        assertTrue(store.saved.isEmpty())

        val doc = add(null)
        store.onSave = { repository.deleteDocument(doc) }
        cloud.sync("alice", doc)
        assertTrue(store.projects.isEmpty())
        assertTrue(driveDao.all("alice").isEmpty())

        val other = add("p1")
        store.onSave = { repository.deleteDocument(other) }
        cloud.giveOwnProject("alice", other)
        assertEquals(setOf("alice" to "p1"), store.projects.keys)
        assertEquals(listOf("p1"), driveDao.all("alice").map { it.projectId })
    }

    @Test
    fun aDocumentThatCouldNotBeLinked_staysItsUsers() = runBlocking {
        for (failure in listOf(IOException("offline"), CloudRefusedException())) {
            val doc = add(null)
            store.down = failure
            assertTrue(runCatching { cloud.sync("alice", doc) }.isFailure)
            assertEquals(BackupState.UNLINKED, row(unlinkedKey(doc.id))!!.state)
            store.down = null
            store.saved.clear()
            cloud.sync("bob", doc)
            assertTrue(store.saved.isEmpty())
            assertNull(dao.getDocumentById(doc.id)!!.cloudProjectId)

            cloud.sync("alice", doc)
            val project = dao.getDocumentById(doc.id)!!.cloudProjectId!!
            assertTrue("alice" to project in store.projects)
            assertNull(row(unlinkedKey(doc.id)))
        }
        // One made as a guest is linked for whoever signs in.
        val guest = add(null)
        cloud.sync("bob", guest)
        assertNotNull(dao.getDocumentById(guest.id)!!.cloudProjectId)
    }

    @Test
    fun aDocumentMadeWhileSignedIn_isItsUsers_fromTheStart() = runBlocking {
        val source = File(context.cacheDir, "source.pdf").apply { writeText("%PDF1 x") }
        DriveSession.source = { DriveAccount("alice", "alice@example.com") }
        try {
            // Neither was linked before the user signed out.
            val own = repository.importExternalPdf(Uri.fromFile(source)).getOrThrow()
            val fromPc = repository.importSyncedPdf(source, "t", "pc-1", "sha").getOrThrow()
            for (doc in listOf(own, fromPc)) {
                cloud.sync("bob", doc)
                assertNull(dao.getDocumentById(doc.id)!!.cloudProjectId)
                repository.deleteDocument(doc)
                assertNull(row(unlinkedKey(doc.id)))
            }
        } finally {
            DriveSession.source = DriveSession::firebaseAccount
        }
    }

    @Test
    fun deletingOneOfTwoDocumentsOfAProject_keepsTheProjectForTheOther() = runBlocking {
        val first = add("p1")
        val second = add("p1")
        driveDao.confirm("alice", "p1", "f", "drive", "md5", null)
        cloud.deleteDocument("alice", second)
        assertFalse(exists(second))
        assertTrue("alice" to "p1" in store.projects)
        val row = row("p1")!!
        assertEquals(BackupState.PENDING, row.state)
        assertEquals(first.id, row.documentId)
        assertEquals("md5", row.confirmedMd5)

        cloud.deleteDocument("alice", first)
        assertEquals(BackupState.DELETE_DOCUMENT, row("p1")!!.state)
    }

    @Test
    fun deletingAProject_deletesEveryLocalCopy_withoutWaitingForTheCloud() = runBlocking {
        val first = add("p1")
        val second = add("p1")
        store.onDelete = { awaitCancellation() } // Offline.
        val deletion = launch { cloud.deleteProject("alice", "p1") }
        delay(500)
        assertFalse(exists(first))
        assertFalse(exists(second))
        assertEquals(BackupState.DELETE, row("p1")!!.state)
        deletion.cancelAndJoin()
    }

    @Test
    fun deletingAFakeTextPdf_keepsTheRealProjectAndItsBackup() = runBlocking {
        val scan = add("p1", claim = false, type = "CREATED", projectType = "SCANNED")
        val text = add(
            "p2", claim = false, type = "CREATED",
            body = "Project restored from Master PDF Cloud\n\nTitle: x\nSource: CREATED\nOriginal Pages: 3"
        )
        cloud.deleteDocument("alice", scan)
        store.down = IOException("offline")
        cloud.deleteDocument("alice", text)
        assertFalse(exists(scan) || exists(text))
        assertEquals(2, store.projects.size)
        assertNull(row("p1"))
        assertNull(row("p2"))
    }

    @Test
    fun offline_aRememberedProject_isDeletedWithItsDocument() = runBlocking {
        prefs.clearDriveBackup("alice")
        val text = add("p1", claim = false, type = "CREATED")
        val scan = add("p2", claim = false, type = "CREATED")
        val unknown = add("p3", claim = false, type = "CREATED")
        store.remembered["alice" to "p1"] = "CREATED"
        store.remembered["alice" to "p2"] = "SCANNED"
        store.down = IOException("offline")
        for (doc in listOf(text, scan, unknown)) cloud.deleteDocument("alice", doc)
        // The made-up PDF of a scan, and one nothing is known of, leave their projects alone.
        assertEquals(listOf("p1"), store.deletions)
        assertFalse(exists(text) || exists(scan) || exists(unknown))
    }

    @Test
    fun withoutAnyBackup_noDeletionIsRemembered() = runBlocking {
        prefs.clearDriveBackup("alice")
        val doc = add("p1")
        cloud.deleteDocument("alice", doc)
        assertNull(row("p1"))
        assertTrue(store.projects.isEmpty())

        // One that another phone may have backed up is remembered, until that can be told.
        store.projects["alice" to "p2"] = "SCANNED"
        cloud.deleteProject("alice", "p2")
        assertEquals(BackupState.DELETE, row("p2")!!.state)
    }

    @Test
    fun guests_onlyDeleteWhatIsOnThePhone() = runBlocking {
        val doc = add("p1")
        cloud.deleteDocument(null, doc)
        assertFalse(exists(doc))
        assertEquals(BackupState.PENDING, row("p1")!!.state)
        assertEquals(1, store.projects.size)
    }

    @Test
    fun anotherUser_onlyDeletesTheCopyOnThePhone() = runBlocking {
        val doc = add("p1")
        prefs.setDriveBackupEnabled("bob", true)
        cloud.deleteDocument("bob", doc)
        assertFalse(exists(doc))
        assertNull(driveDao.find("bob", "p1"))
        assertEquals(BackupState.PENDING, row("p1")!!.state)
        prefs.clearDriveBackup("bob")
    }

    @Test
    fun linkingTwiceAtOnce_makesOneProject() = runBlocking {
        val doc = add(null)
        val both = List(2) { launch { cloud.sync("alice", doc) } }
        both.forEach { it.join() }
        assertEquals(1, store.projects.size)
        assertEquals(store.projects.keys.single().second, dao.getDocumentById(doc.id)!!.cloudProjectId)
    }

    @Test
    fun linkingThatFails_isTriedWithTheSameProject() = runBlocking {
        val doc = add(null)
        store.down = IOException("offline")
        assertTrue(runCatching { cloud.sync("alice", doc) }.isFailure)
        assertNull(dao.getDocumentById(doc.id)!!.cloudProjectId)
        store.down = null
        cloud.sync("alice", doc)
        assertEquals(1, store.projects.size)
        assertEquals(BackupState.PENDING, row(store.projects.keys.single().second)!!.state)
    }

    @Test
    fun aProjectOfItsOwn_takesTheAnnotationsAlong_andLeavesTheOldBackup() = runBlocking {
        val doc = add("p1")
        driveDao.confirm("alice", "p1", "f", "drive", "md5", null)
        repository.savePageStrokes(doc.id, 0, listOf(InkStroke(listOf(NormalizedPoint(0f, 0f)), 0, 0.01f, isHighlighter = false)))
        val own = cloud.giveOwnProject("alice", doc)!!
        assertNotEquals("p1", own)
        assertEquals(own, dao.getDocumentById(doc.id)!!.cloudProjectId)
        assertEquals(setOf(0), store.annotations[own]?.keys)
        assertNull(row("p1"))
        assertNull(row(own)!!.confirmedMd5)
        assertTrue("alice" to "p1" in store.projects)
    }
}

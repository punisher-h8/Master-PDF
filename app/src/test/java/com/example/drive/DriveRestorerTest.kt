package com.example.drive

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudPdfProject
import com.example.cloud.FakeProjectStore
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfRepository
import com.example.sync.PcSyncContent
import com.example.sync.RetryBackoff
import com.example.sync.ShadowPdfReader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class DriveRestorerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alice = DriveAccount("alice", "alice@example.com")
    private var account: DriveAccount? = alice
    private val drive = FakeDrive()
    private lateinit var database: FolioDatabase
    private lateinit var repository: PdfRepository
    private lateinit var restorer: DriveRestorer

    @Before
    fun setUp() {
        File(context.filesDir, "pdfs").deleteRecursively()
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        repository = PdfRepository(context, database.pdfDao(), database.syncDao(), database.driveBackupDao())
        restorer = DriveRestorer(context, repository, { drive }, { account })
    }

    @After
    fun tearDown() = database.close()

    private fun project(id: String, body: String? = null) = CloudPdfProject(
        id = id, title = "Title $id", sourceType = "SCANNED", lastReadPage = 1, favorite = true, editableBody = body,
        annotationsSummary = "0::strokes"
    )

    private suspend fun documents() = database.pdfDao().getLocalDocuments()
    private fun storedFiles() = File(context.filesDir, "pdfs").listFiles().orEmpty().toList()

    @Test
    fun aProject_comesBackExactly_asANormalDocument() = runBlocking {
        drive.put("p1", "%PDF2 older")
        val newest = drive.put("p1", "%PDF3 newest")
        val id = restorer.restore(alice, project("p1"))
        val doc = documents().single()
        assertEquals(id, doc.id)
        assertEquals("%PDF3 newest", File(doc.uriString).readText())
        assertEquals(listOf("Title p1", 3, "p1", "SCANNED", true, 1), listOf(doc.title, doc.pageCount, doc.cloudProjectId, doc.sourceType, doc.isFavorite, doc.lastReadPage))
        assertEquals("strokes", database.pdfDao().getAnnotationsForDocument(doc.id).single().strokesPayload)
        val row = database.driveBackupDao().find("alice", "p1")!!
        assertEquals(DriveBackupEntity("alice", "p1", doc.id, fileFingerprint(File(doc.uriString)), newest.id, newest.md5, null, BackupState.DONE, row.updatedAt), row)
        // A name that never comes from a title or a project.
        assertTrue(File(doc.uriString).name.startsWith("pc-"))

        // Again: the same document.
        assertEquals(id, restorer.restore(alice, project("p1")))
        assertEquals(1, documents().size)
    }

    @Test
    fun aRestoredDocument_isNotUploadedAgain_andIsSentToThePcLikeAnyOther() = runBlocking {
        val prefs = AppPreferencesRepository(context)
        prefs.setDriveBackupEnabled("alice", true)
        drive.put("p1", "%PDF1 x")
        restorer.restore(alice, project("p1"))
        val engine = DriveBackupEngine(
            database.pdfDao(), database.driveBackupDao(), prefs, { drive }, { account },
            CloudDocuments(repository, database.pdfDao(), database.driveBackupDao(), prefs, FakeProjectStore()),
            RetryBackoff { 0L }
        )
        engine.runOnce()
        assertTrue(drive.uploads.isEmpty())
        val items = PcSyncContent(context, repository, database.pdfDao()).items(database.syncDao().all())
        assertEquals(listOf("PDF"), items.map { it.kind })
        prefs.clearDriveBackup("alice")
    }

    @Test
    fun aDocumentThatLostItsFile_getsItBack() = runBlocking {
        drive.put("p1", "%PDF1 x")
        val id = restorer.restore(alice, project("p1"))!!
        File(documents().single().uriString).delete()
        assertNull(repository.localDocumentOf("p1"))
        assertEquals(id, restorer.restore(alice, project("p1")))
        assertEquals("%PDF1 x", File(documents().single().uriString).readText())
    }

    @Test
    fun withoutABackup_nothingIsMadeUp() = runBlocking {
        assertNull(restorer.restore(alice, project("p1")))
        assertTrue(documents().isEmpty())
    }

    @Test
    fun aFailure_isNeverCalledMissing_andLeavesNothingBehind() = runBlocking {
        drive.put("p1", "%PDF1 x")
        drive.put("p2", "not a pdf")
        for (error in listOf(offline, DrivePermissionException(), DriveChecksumException())) {
            drive.beforeDownload = { throw error }
            try {
                restorer.restore(alice, project("p1"))
                fail()
            } catch (e: IOException) {
                // Coroutines may hand over a copy.
                assertEquals(error.javaClass, e.javaClass)
            }
        }
        drive.beforeDownload = {}
        try {
            restorer.restore(alice, project("p2"))
            fail()
        } catch (e: com.example.data.UnreadablePdfException) {
            // Expected.
        }
        assertTrue(documents().isEmpty())
        assertTrue(storedFiles().isEmpty())
    }

    @Test
    fun restoreAll_bringsOnlyWhatIsMissing_andCanBeRepeated() = runBlocking {
        val projects = listOf("p1", "p2", "p3", "p4").map { project(it) }
        for (id in listOf("p1", "p2", "p3")) drive.put(id, "%PDF1 $id")
        drive.put("foreign", "%PDF1 x")
        restorer.restore(alice, projects[0])
        assertEquals(listOf("p2", "p3"), restorer.missing(alice, projects).map { it.first.id })

        val progress = mutableListOf<Pair<Int, Int>>()
        drive.beforeDownload = { if (it.name == "p2.pdf") throw DriveChecksumException() }
        assertEquals(RestoreSummary(restored = 1, total = 2), restorer.restoreAll(alice, projects) { done, total -> progress += done to total })
        assertEquals(listOf(0 to 2, 1 to 2), progress.distinct())

        drive.beforeDownload = {}
        assertEquals(RestoreSummary(1, 1), restorer.restoreAll(alice, projects) { _, _ -> })
        assertEquals(RestoreSummary(0, 0), restorer.restoreAll(alice, projects) { _, _ -> })
        assertEquals(setOf("p1", "p2", "p3"), documents().map { it.cloudProjectId }.toSet())
        assertEquals(3, documents().size)
    }

    @Test
    fun restoreAll_stopsWhenTheNetworkIsGone_andWhenAnotherUserSignsIn() = runBlocking {
        val projects = listOf("p1", "p2").map { project(it) }
        projects.forEach { drive.put(it.id, "%PDF1 x") }
        drive.beforeDownload = { throw offline }
        try {
            restorer.restoreAll(alice, projects) { _, _ -> }
            fail()
        } catch (e: IOException) {
            assertTrue(e.isTransient())
        }
        drive.beforeDownload = { account = DriveAccount("bob", "bob@example.com") }
        restorer.restoreAll(alice, projects) { _, _ -> }
        assertTrue(documents().isEmpty())
        assertTrue(storedFiles().isEmpty())
    }

    @Test
    fun onlyProjectsWithTheirText_areRebuilt() = runBlocking {
        assertNull(repository.rebuildFromText("alice", project("p1")))
        assertNull(repository.rebuildFromText("alice", project("p1", body = " ")))
        assertTrue(documents().isEmpty())
    }
}

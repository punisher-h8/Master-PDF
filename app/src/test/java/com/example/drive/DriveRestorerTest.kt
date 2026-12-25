package com.example.drive

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudPdfProject
import com.example.cloud.FakeProjectStore
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfAnnotationEntity
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.PdfSourceType
import com.example.pdf.PdfSecurityAndToolsEngine
import com.example.sync.PcSyncContent
import com.example.sync.RetryBackoff
import com.example.sync.ShadowPdfReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        assertNull(repository.localDocumentOf("alice", project("p1")))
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
    fun onlyDocumentsWrittenInTheApp_areRebuilt() = runBlocking {
        suspend fun rebuild(type: String, body: String?) =
            repository.rebuildFromText("alice", project("p1", body = body).copy(sourceType = type))
        assertNull(rebuild("CREATED", null))
        assertNull(rebuild("CREATED", " "))
        assertNull(rebuild("CREATED", PLACEHOLDER))
        // Text that was recognised in a scan or an import is not the document.
        for (type in PdfSourceType.entries - PdfSourceType.CREATED) assertNull(type.name, rebuild(type.name, "OCR text"))
        assertTrue(documents().isEmpty())
    }

    // Made-up PDFs of versions up to 1.1.0

    private suspend fun addFake(body: String? = PLACEHOLDER, edited: Boolean = false, locked: Boolean = false): PdfDocumentEntity {
        val file = File(context.filesDir, "pdfs/fake.pdf").apply { parentFile!!.mkdirs(); writeText("%PDF1 fake") }
        val thumbnail = File(context.filesDir, "fake.jpg").apply { writeText("x") }
        val copy = File(context.filesDir, "protected.pdf").apply { writeText("x") }
        val doc = PdfDocumentEntity(
            title = "Title p1", uriString = file.path, isLocalFile = true, fileSizeBytes = 10, pageCount = 1,
            sourceType = "CREATED", cloudProjectId = "p1", editableBody = body, tags = "mine", thumbnailPath = thumbnail.path,
            isLocked = locked, lockHash = "h".takeIf { locked }, protectedExportPath = copy.path.takeIf { locked }
        )
        file.setLastModified(doc.createdAt + if (edited) 60_000 else -50)
        val id = database.pdfDao().insertDocument(doc)
        database.pdfDao().upsertAnnotation(PdfAnnotationEntity(id, 0, "added by the user"))
        return doc.copy(id = id)
    }

    @Test
    fun aMadeUpPdf_isNotTheDocument_andTheRealOneTakesItsPlace() = runBlocking {
        for (body in listOf(PLACEHOLDER, "OCR text")) {
            withContext(Dispatchers.IO) { database.clearAllTables() }
            drive.files.clear()
            drive.put("p1", "%PDF3 real")
            val fake = addFake(body, locked = true)
            val project = project("p1", body = "OCR text")
            assertNull(repository.localDocumentOf("alice", project))
            assertEquals(1, restorer.missing(alice, listOf(project)).size)

            assertEquals(fake.id, restorer.restore(alice, project))
            val doc = documents().single()
            assertEquals("%PDF3 real", File(doc.uriString).readText())
            assertEquals(listOf("SCANNED", 3, "mine", "OCR text"), listOf(doc.sourceType, doc.pageCount, doc.tags, doc.editableBody))
            assertEquals("added by the user", database.pdfDao().getAnnotationsForDocument(doc.id).single().strokesPayload)
            assertFalse(File(fake.uriString).exists())
            assertFalse(File(fake.thumbnailPath!!).exists())
            // The protected copy was one of the made-up PDF.
            assertTrue(doc.isLocked)
            assertNull(doc.protectedExportPath)
            assertEquals(fake.id, repository.localDocumentOf("alice", project))
        }
    }

    @Test
    fun aMadeUpPdfThatWasEdited_staysAsADocumentOfItsOwn() = runBlocking {
        drive.put("p1", "%PDF3 real")
        val fake = addFake(edited = true)
        val id = restorer.restore(alice, project("p1"))!!
        assertNotEquals(fake.id, id)
        assertEquals("%PDF3 real", File(repository.getDocumentById(id)!!.uriString).readText())
        val kept = repository.getDocumentById(fake.id)!!
        assertNull(kept.cloudProjectId)
        assertEquals("%PDF1 fake", File(kept.uriString).readText())
    }

    @Test
    fun aFailedRestore_leavesTheMadeUpPdfAsItWas() = runBlocking {
        drive.put("p1", "not a pdf")
        val fake = addFake()
        assertTrue(runCatching { restorer.restore(alice, project("p1")) }.isFailure)
        assertEquals(fake, documents().single())
        assertTrue(File(fake.uriString).exists())
    }

    // Locks

    @Test
    fun aLockedDocument_comesBackLocked_andItsOpenFileGoesNowhere() = runBlocking {
        val hash = PdfSecurityAndToolsEngine.hashPassword("secret")
        drive.put("p1", "%PDF1 private", lockHash = hash)
        val doc = repository.getDocumentById(restorer.restore(alice, project("p1"))!!)!!
        assertTrue(doc.isLocked)
        assertTrue(repository.verifyDocumentPassword(doc, "secret"))
        assertFalse(repository.verifyDocumentPassword(doc, "other"))
        assertEquals(hash, database.driveBackupDao().find("alice", "p1")!!.lockHash)

        assertTrue(PcSyncContent(context, repository, database.pdfDao()).items(database.syncDao().all()).isEmpty())
        assertNull(repository.getShareUri(doc))
        val target = File(context.cacheDir, "export.pdf")
        assertFalse(repository.saveDocumentToUri(doc, Uri.fromFile(target)))
        assertFalse(target.exists())
    }

    private suspend fun addLocal(text: String, project: String? = null): Long {
        val file = File(context.filesDir, "pdfs/${System.nanoTime()}.pdf").apply { parentFile!!.mkdirs(); writeText(text) }
        return database.pdfDao().insertDocument(
            PdfDocumentEntity(
                title = "From the PC", uriString = file.path, isLocalFile = true, fileSizeBytes = file.length(),
                pageCount = 1, cloudProjectId = project
            )
        )
    }

    @Test
    fun aBackupThatIsAlreadyOnThePhone_isLinked_notDownloaded() = runBlocking {
        drive.put("p1", "%PDF1 the book", lockHash = "lock")
        addLocal("%PDF1 theother")
        val id = addLocal("%PDF1 the book")
        drive.beforeDownload = { throw offline }
        assertEquals(id, restorer.restore(alice, project("p1")))
        assertEquals(2, documents().size)
        val doc = repository.getDocumentById(id)!!
        assertEquals(listOf("p1", true, "lock"), listOf(doc.cloudProjectId, doc.isLocked, doc.lockHash))
        assertEquals("strokes", database.pdfDao().getAnnotationsForDocument(id).single().strokesPayload)
        val row = database.driveBackupDao().find("alice", "p1")!!
        assertEquals(BackupState.DONE, row.state)
        assertEquals(fileFingerprint(File(doc.uriString)), row.fingerprint)
    }

    @Test
    fun linkingAnIdenticalFile_deletesOnlyAnUntouchedMadeUpPdf() = runBlocking {
        suspend fun restoreBeside(fake: PdfDocumentEntity): Long {
            val id = addLocal("%PDF1 the book")
            assertEquals(id, restorer.restore(alice, project("p1")))
            assertEquals("p1", repository.getDocumentById(id)!!.cloudProjectId)
            return fake.id
        }
        drive.put("p1", "%PDF1 the book")
        assertNull(repository.getDocumentById(restoreBeside(addFake())))

        // The user's own text over the scan, written offline.
        withContext(Dispatchers.IO) { database.clearAllTables() }
        val text = addFake(body = null)
        database.driveBackupDao().keepFor("alice", text.id)
        val kept = repository.getDocumentById(restoreBeside(text))!!
        assertNull(kept.cloudProjectId)
        assertTrue(File(kept.uriString).exists())
    }

    @Test
    fun linkingAnIdenticalFile_neverTouchesTheRealDocument() = runBlocking {
        drive.put("p1", "%PDF1 the book")
        val real = addLocal("%PDF1 x", project = "p1")
        database.driveBackupDao().claim("alice", "p1", real)
        File(repository.getDocumentById(real)!!.uriString).delete()
        val same = addLocal("%PDF1 the book")
        // It lost its file, and gets that back.
        assertEquals(real, restorer.restore(alice, project("p1")))
        assertEquals("%PDF1 the book", File(repository.getDocumentById(real)!!.uriString).readText())
        assertNull(repository.getDocumentById(same)!!.cloudProjectId)
    }

    @Test
    fun aSameFileThatIsAnothersOrAnotherProjects_isNotTaken() = runBlocking {
        drive.put("p1", "%PDF1 the book")
        val linked = addLocal("%PDF1 the book", project = "p2")
        val bobs = addLocal("%PDF1 the book")
        database.driveBackupDao().upsert(
            DriveBackupEntity("bob", unlinkedKey(bobs), bobs, null, null, null, null, BackupState.UNLINKED)
        )
        val id = restorer.restore(alice, project("p1"))!!
        assertTrue(id != linked && id != bobs)
        assertNull(repository.getDocumentById(bobs)!!.cloudProjectId)
        assertEquals("p2", repository.getDocumentById(linked)!!.cloudProjectId)
    }

    @Test
    fun onceUnlocked_aRestoredDocumentCanBeShared_asAProtectedCopy() = runBlocking {
        drive.put("p1", "%PDF1 private", lockHash = PdfSecurityAndToolsEngine.hashPassword("secret"))
        val id = restorer.restore(alice, project("p1"))!!
        repository.ensureProtectedCopy(id, "wrong")
        assertNull(repository.getDocumentById(id)!!.protectedExportPath)
        repository.ensureProtectedCopy(id, "secret")
        val doc = repository.getDocumentById(id)!!
        assertTrue(File(doc.protectedExportPath!!).exists())
        assertTrue(doc.isLocked && repository.verifyDocumentPassword(doc, "secret"))
    }

    private companion object {
        const val PLACEHOLDER = "Project restored from Master PDF Cloud\n\nTitle: x\nSource: SCANNED\nOriginal Pages: 3"
    }
}

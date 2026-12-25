package com.example.sync

import android.content.Context
import android.graphics.Bitmap
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpExchange
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.NormalizedPoint
import com.example.data.InkStroke
import com.example.data.PcLink
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.PdfSourceType
import com.example.data.ScanFilterMode
import com.example.data.ScannedPageItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class, ShadowOpenNetwork::class])
class PcSyncEngineContentTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val pc = FakePc()
    private var clock = 0L
    private var found: PcEndpoint? = PcEndpoint("192.168.1.5", 53317)
    private var render: (File) -> File? = { it.apply { writeText("%PDF1 with strokes") } }
    private val link = PcLink("PC", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L)

    private lateinit var database: FolioDatabase
    private lateinit var repository: PdfRepository
    private lateinit var engine: PcSyncEngine
    private lateinit var gallery: FakeGallery

    private val dao get() = database.pdfDao()
    private val syncDao get() = database.syncDao()
    private val cache = File(context.cacheDir, "pc-sync")

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        repository = PdfRepository(context, dao, syncDao, database.driveBackupDao())
        engine = PcSyncEngine(
            context, repository, dao, syncDao, prefs,
            clientFactory = { _, _ -> pc },
            findEndpoint = { _, _ -> found },
            content = PcSyncContent(context, repository, dao) { _, _, target -> render(target) },
            backoff = RetryBackoff { clock },
            uploadBackoff = RetryBackoff { clock },
            outOfMemory = mutableSetOf(),
            background = CoroutineScope(Dispatchers.Unconfined)
        )
        gallery = Robolectric.buildContentProvider(FakeGallery::class.java).create("media").get()
        gallery.folder = folder.newFolder()
        addWifiNetwork(context)
        prefs.setPcLink(link)
    }

    @After
    fun tearDown() = runBlocking {
        prefs.setPcLink(null)
        database.close()
    }

    private suspend fun addDocument(title: String, text: String = "%PDF1 $title"): PdfDocumentEntity {
        val file = File(folder.root, "$title.pdf").apply { writeText(text) }
        val doc = PdfDocumentEntity(
            title = title, uriString = file.absolutePath, isLocalFile = true, fileSizeBytes = file.length(), pageCount = 1
        )
        return doc.copy(id = dao.insertDocument(doc))
    }

    private suspend fun annotate(doc: PdfDocumentEntity) = repository.savePageStrokes(
        doc.id, 0, listOf(InkStroke(points = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.2f, 0.2f)), colorArgb = 0, widthFraction = 0.01f, isHighlighter = false))
    )

    private suspend fun lock(doc: PdfDocumentEntity, protectedPath: String?) =
        dao.updateDocumentLock(doc.id, isLocked = true, lockHash = "h", protectedExportPath = protectedPath)

    private suspend fun documents() = dao.getLocalDocuments()

    @Test
    fun aListThatFailsWhileThePcAnswers_leavesThePassIncomplete() = runBlocking {
        pc.listError = IOException("HTTP 500")
        val failed = engine.runOnce()
        assertTrue(failed.reachable)
        assertFalse(failed.complete)
        pc.listError = null
        assertTrue(engine.runOnce().complete)
    }

    // The phone's side of the upload

    @Test
    fun lockedDocument_uploadsProtectedFile() = runBlocking {
        val doc = addDocument("Secret")
        annotate(doc)
        val copy = folder.newFile("protected.pdf").apply { writeText("encrypted") }
        lock(doc, copy.absolutePath)

        assertEquals(SyncOutcome(1, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        val upload = pc.uploads.single()
        assertArrayEquals(copy.readBytes(), upload.bytes)
        assertEquals(sha256Hex("encrypted"), upload.sha256)
        assertEquals("pdf", upload.kind)
        assertEquals(doc.id.toString(), upload.itemKey)
        assertEquals("Secret", upload.title)
        assertTrue(copy.exists())
    }

    @Test
    fun lockedDocument_withoutProtectedFile_isNeverSentOpen() = runBlocking {
        val doc = addDocument("Secret")
        lock(doc, null)
        assertEquals(0, engine.runOnce().uploaded)
        lock(doc, File(folder.root, "missing.pdf").absolutePath)
        assertEquals(0, engine.runOnce().uploaded)
        assertTrue(pc.uploads.isEmpty())
    }

    @Test
    fun annotatedDocument_uploadsRenderedCopy_andCleansCache() = runBlocking {
        val doc = addDocument("Notes")
        cache.mkdirs()
        File(cache, "left by a crash").writeText("x")
        annotate(doc)
        engine.runOnce()
        assertEquals("%PDF1 with strokes", pc.uploads.single().bytes.decodeToString())
        assertEquals(emptyList<String>(), cache.list()!!.toList())
        assertEquals("%PDF1 Notes", File(doc.uriString).readText())

        // A second render would differ, but nothing changed, so there is none.
        render = { throw AssertionError("rendered again") }
        assertEquals(0, engine.runOnce().uploaded)
        assertEquals(1, pc.uploads.size)
    }

    @Test
    fun renamedDocument_isSentUnderItsNewTitle() = runBlocking {
        val doc = addDocument("Old")
        val baseline = addDocument("Baseline")
        SyncPlanner.baseline(engine.collectLocalItems().filter { it.title == "Baseline" }).forEach { syncDao.upsert(it) }
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        assertEquals(listOf("Old"), pc.uploads.map { it.title })

        repository.renameDocument(doc.id, "New")
        repository.renameDocument(baseline.id, "Renamed baseline")
        repository.renameDocument(documents().first { it.title == "Book" }.id, "Renamed book")
        assertEquals(2, engine.runOnce().uploaded)
        assertEquals(listOf("Old", "New", "Renamed baseline"), pc.uploads.map { it.title })
        assertEquals(pc.uploads[0].itemKey, pc.uploads[1].itemKey)
        assertEquals(0, engine.runOnce().uploaded)
    }

    @Test
    fun outOfMemory_isForgottenWhenTheItemChanges() = runBlocking {
        val doc = addDocument("Big pages")
        annotate(doc)
        render = { throw OutOfMemoryError() }
        assertEquals(1, engine.runOnce().pending)
        repository.renameDocument(doc.id, "Renamed")
        assertEquals(1, engine.runOnce().pending)
        assertEquals(0, syncDao.skippedCount())
        assertEquals(0, engine.runOnce().pending)
        assertEquals(1, syncDao.skippedCount())
    }

    @Test
    fun itemThatCannotBeSent_isSkippedUntilItChanges() = runBlocking {
        val broken = addDocument("Broken")
        annotate(broken)
        val huge = addDocument("Huge")
        RandomAccessFile(huge.uriString, "rw").use { it.setLength(524_288_001L) }
        val image = gallery.add("unreadable.jpg", "x")
        syncDao.edit("IMAGE", image.toString())
        File(gallery.folder, "1").delete()
        var renders = 0
        render = { renders++; throw OutOfMemoryError("page too large") }

        // Memory may only have been short for a moment: the page too large for it gets a second try.
        assertEquals(SyncOutcome(0, 0, 1, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(2, syncDao.skippedCount())
        assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(3, syncDao.skippedCount())
        engine.runOnce()
        assertEquals(2, renders)
        assertTrue(pc.uploads.isEmpty())

        // On request it is tried again, and so it is once it has changed.
        engine.queueAllExisting()
        assertEquals(0, syncDao.skippedCount())
        engine.runOnce()
        assertEquals(3, renders)
        assertEquals(3, syncDao.skippedCount())
        render = { it.apply { writeText("%PDF1 fine") } }
        repository.renameDocument(broken.id, "Fixed")
        assertEquals(1, engine.runOnce().uploaded)
        repository.deleteDocument(huge)
        gallery.delete(image)
        engine.runOnce()
        assertEquals(0, syncDao.skippedCount())
    }

    @Test
    fun refusalByThePc_staysPending() = runBlocking {
        addDocument("A")
        pc.answer = { UploadResult.REJECTED }
        assertEquals(1, engine.runOnce().pending)
        assertEquals(0, syncDao.skippedCount())
        clock += 60_000L
        engine.runOnce()
        assertEquals(2, pc.uploads.size)
    }

    @Test
    fun busyResult_retriedNextRun() = runBlocking {
        addDocument("Report")
        pc.answer = { UploadResult.BUSY }
        assertEquals(SyncOutcome(0, 0, 1, reachable = true, unauthorized = false), engine.runOnce())
        pc.answer = { UploadResult.SAVED }
        clock += 60_000L
        assertEquals(SyncOutcome(1, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(0, engine.runOnce().uploaded)
    }

    @Test
    fun busyFile_isSentLessAndLessOften_andHoldsUpNothing() = runBlocking {
        val open = addDocument("Open on the PC")
        pc.answer = { if (it.title.startsWith("Open")) UploadResult.BUSY else UploadResult.SAVED }
        engine.runOnce()
        fun tries() = pc.uploads.count { it.title.startsWith("Open") }

        for ((earlier, minutes) in listOf(1, 2, 4, 8, 16, 32, 60, 60).withIndex()) {
            clock += minutes * 60_000L - 1
            assertEquals(1, engine.runOnce().pending)
            assertEquals("still waiting for $minutes minutes", earlier + 1, tries())
            clock += 1
            engine.runOnce()
            assertEquals("tried after $minutes minutes", earlier + 2, tries())
        }

        // Another document goes at once, and so does this one after a change or on request.
        addDocument("New")
        assertEquals(1, engine.runOnce().uploaded)
        val before = tries()
        repository.renameDocument(open.id, "Open, renamed")
        engine.runOnce()
        assertEquals(before + 1, tries())
        engine.runOnce()
        assertEquals(before + 1, tries())
        engine.runOnce(manual = true)
        assertEquals(before + 2, tries())
    }

    @Test
    fun pcGoneDuringAnUpload_doesNotHoldTheItemBack() = runBlocking {
        addDocument("A")
        pc.answer = { pc.status = PcStatus.UNREACHABLE; throw IOException("reset") }
        engine.runOnce()
        pc.status = PcStatus.OK
        pc.answer = { UploadResult.SAVED }
        assertEquals(1, engine.runOnce().uploaded)
    }

    @Test
    fun failingItem_doesNotBlockTheOthers() = runBlocking {
        annotate(addDocument("A"))
        addDocument("B")
        addDocument("C")
        render = { throw IllegalStateException("bad page") }
        pc.answer = { if (it.title == "B") throw IOException("reset") else UploadResult.SAVED }
        assertEquals(SyncOutcome(1, 0, 1, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(1, syncDao.skippedCount())
        assertEquals(listOf("B", "C"), pc.uploads.map { it.title })
    }

    @Test
    fun pcGoneDuringUpload_stopsThePass_andKeepsEverythingPending() = runBlocking {
        listOf("A", "B", "C").forEach { addDocument(it) }
        pc.answer = { pc.status = PcStatus.UNREACHABLE; throw IOException("reset") }
        assertEquals(SyncOutcome(0, 0, 3, reachable = false, unauthorized = false), engine.runOnce())
        assertEquals(1, pc.uploads.size)
        assertTrue(prefs.pcLinkFlow.first()!!.enabled)
    }

    @Test
    fun revokedToken_seenAsBrokenUpload_stopsSyncUntilPairedAgain() = runBlocking {
        addDocument("A")
        addDocument("B")
        pc.answer = { pc.status = PcStatus.UNAUTHORIZED; throw IOException("broken pipe") }
        assertEquals(SyncOutcome(0, 0, 2, reachable = true, unauthorized = true), engine.runOnce())
        assertEquals(1, pc.uploads.size)
        // Not the user's doing, so their switch stays as it was.
        assertEquals(link.copy(revoked = true), prefs.pcLinkFlow.first())
        // The next pass does not even look for the PC, also after the user has turned sync off and on.
        pc.status = PcStatus.OK
        assertFalse(engine.runOnce().reachable)
        prefs.setPcSyncEnabled(false)
        prefs.setPcSyncEnabled(true)
        assertFalse(engine.runOnce().reachable)
        assertEquals(1, pc.uploads.size)

        // An answer to an old token does not concern a new one.
        prefs.setPcLink(link.copy(deviceToken = "newer"))
        prefs.setPcRevoked("token")
        assertFalse(prefs.pcLinkFlow.first()!!.revoked)
    }

    @Test
    fun unreachablePc_countsWhatWaits_andDropsWhatWasDeleted() = runBlocking {
        found = null
        val doc = addDocument("A")
        addDocument("B")
        assertEquals(SyncOutcome(0, 0, 2, reachable = false, unauthorized = false), engine.runOnce())
        repository.deleteDocument(doc)
        assertEquals(1, engine.runOnce().pending)
    }

    @Test
    fun unlinkedDuringAPass_stopsIt() = runBlocking {
        addDocument("A")
        addDocument("B")
        pc.answer = { runBlocking { prefs.setPcLink(null) }; UploadResult.SAVED }
        assertEquals(1, engine.runOnce().uploaded)
    }

    // The PC's files

    @Test
    fun pcFile_importedOnce_thenReplacedWhenChanged() = runBlocking {
        pc.put("f1", "كتاب.PDF", "%PDF1 first")
        assertEquals(1, engine.runOnce().downloaded)
        val doc = documents().single()
        assertEquals("كتاب", doc.title)
        assertEquals(PdfSourceType.IMPORTED.name, doc.sourceType)
        assertEquals("%PDF1 first", File(doc.uriString).readText())
        assertEquals("FROM_PC", syncDao.find("PDF", doc.id.toString())!!.state)
        assertEquals(doc.id, syncDao.find("PC_PDF", "f1")!!.linkedDocId)

        assertEquals(0, engine.runOnce().downloaded)
        assertEquals(listOf("f1"), pc.downloads)

        annotate(doc)
        pc.put("f1", "كتاب.PDF", "%PDF2 second, longer")
        assertEquals(1, engine.runOnce().downloaded)
        val replaced = documents().single()
        assertEquals("%PDF2 second, longer", File(doc.uriString).readText())
        assertEquals(doc.copy(fileSizeBytes = 20, pageCount = 2, thumbnailPath = replaced.thumbnailPath), replaced)
        assertEquals(1, dao.getAnnotationsForDocument(doc.id).size)
        val item = engine.collectLocalItems().single { it.kind == "PDF" }
        assertEquals(item.fingerprint, syncDao.find("PDF", doc.id.toString())!!.fingerprint)
        assertEquals(0, engine.runOnce().downloaded)
        assertTrue(pc.uploads.all { it.title == "كتاب (نسخة الهاتف)" })
        // No staging file is left in the library folder.
        assertEquals(listOf(File(doc.uriString).name), File(doc.uriString).parentFile!!.list()!!.toList())
    }

    @Test
    fun importedPcFile_neverUploadedBack() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        repository.renameDocument(documents().single().id, "Renamed")
        engine.runOnce()
        engine.queueAllExisting()
        engine.runOnce()
        assertTrue(pc.uploads.isEmpty())

        // Not after linking again either, and it is not imported a second time.
        engine.unlink()
        assertNull(prefs.pcLinkFlow.first())
        assertEquals(1, pc.unpaired)
        prefs.setPcLink(link)
        assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(1, documents().size)
    }

    private suspend fun importBook(): PdfDocumentEntity {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        return documents().single()
    }

    private fun sentCopies() = pc.uploads.map { Triple(it.kind, it.itemKey, it.title) }

    @Test
    fun annotatedPcFile_isSentAsACopyOfItsOwn_oncePerChange() = runBlocking {
        val doc = importBook()
        val fromPc = syncDao.find("PDF", doc.id.toString())
        render = { it.apply { writeText("%PDF1 with strokes") } }
        annotate(doc)
        assertEquals(SyncOutcome(1, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        val copy = Triple("pdf", "a${doc.id}", "Book (نسخة الهاتف)")
        assertEquals(listOf(copy), sentCopies())
        assertEquals("%PDF1 with strokes", pc.uploads.single().bytes.decodeToString())
        assertEquals(fromPc, syncDao.find("PDF", doc.id.toString()))
        assertEquals("%PDF1 book", File(doc.uriString).readText())
        repeat(2) { assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce()) }

        // The PC's version changes: that is taken in, and the copy made from it is sent once.
        pc.put("f1", "Book.pdf", "%PDF1 second edition")
        assertEquals(SyncOutcome(0, 1, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(SyncOutcome(1, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals(listOf(copy, copy), sentCopies())
        assertEquals(listOf("f1", "f1"), pc.downloads)

        Thread.sleep(5) // Annotations are told apart by their time.
        annotate(doc)
        assertEquals(1, engine.runOnce().uploaded)
        repository.renameDocument(doc.id, "Novel")
        assertEquals(1, engine.runOnce().uploaded)
        assertEquals(copy.copy(third = "Novel (نسخة الهاتف)"), sentCopies().last())
        assertEquals(0, engine.runOnce().uploaded)
        assertEquals(1, documents().size)
    }

    @Test
    fun annotatedPcFile_withoutItsAnnotations_isLeftAlone() = runBlocking {
        val doc = importBook()
        annotate(doc)
        engine.runOnce()
        repository.savePageStrokes(doc.id, 0, emptyList())
        assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        engine.queueAllExisting()
        engine.runOnce()
        assertEquals(1, pc.uploads.size)

        // Removed before it was sent: nothing waits either.
        found = null
        annotate(doc)
        assertEquals(1, engine.runOnce().pending)
        repository.savePageStrokes(doc.id, 0, emptyList())
        assertEquals(0, engine.runOnce().pending)
    }

    @Test
    fun annotatedPcFile_thatIsLocked_goesAsItsProtectedCopyOrNotAtAll() = runBlocking {
        val doc = importBook()
        annotate(doc)
        lock(doc, null)
        assertEquals(0, engine.runOnce().uploaded)
        val encrypted = folder.newFile("protected.pdf").apply { writeText("encrypted") }
        lock(doc, encrypted.absolutePath)
        assertEquals(1, engine.runOnce().uploaded)
        assertEquals("encrypted", pc.uploads.single().bytes.decodeToString())
        assertEquals("a${doc.id}", pc.uploads.single().itemKey)
    }

    @Test
    fun annotatedPcFile_isBaselinedByPairing_andSentOnRequest() = runBlocking {
        val doc = importBook()
        annotate(doc)
        TestHttpsServer().use { server ->
            server.pairingAnswers("new")
            assertEquals(PairResult.PAIRED, engine.pairWith(server.payload(), "Phone"))
        }
        assertEquals("BASELINE", syncDao.find("PDF_COPY", doc.id.toString())!!.state)
        assertEquals("FROM_PC", syncDao.find("PDF", doc.id.toString())!!.state)
        assertEquals(0, engine.runOnce().uploaded)
        engine.queueAllExisting()
        assertEquals(1, syncDao.pendingCount())
        assertEquals(1, engine.runOnce().uploaded)
        assertEquals(listOf("a${doc.id}"), pc.uploads.map { it.itemKey })

        engine.unlink()
        assertNull(syncDao.find("PDF_COPY", doc.id.toString()))
        assertEquals("FROM_PC", syncDao.find("PDF", doc.id.toString())!!.state)
    }

    @Test
    fun aPcFileThatIsAlreadyOnThePhone_isLinked_notImportedAgain() = runBlocking {
        // Restored from Drive, for example. Another document only has the same size.
        val doc = addDocument("Book", "%PDF1 the book")
        addDocument("Other", "%PDF1 theother")
        pc.put("f1", "Book.pdf", "%PDF1 the book")
        assertEquals(0, engine.runOnce().downloaded)
        assertTrue(pc.downloads.isEmpty())
        assertEquals(2, documents().size)
        assertEquals(doc.id, syncDao.find("PC_PDF", "f1")!!.linkedDocId)
        // It is the PC's by now, so it is not sent back, and a new version replaces it.
        pc.uploads.clear()
        engine.runOnce()
        assertTrue(pc.uploads.isEmpty())
        pc.put("f1", "Book.pdf", "%PDF2 second edition")
        engine.runOnce()
        assertEquals(2, documents().size)
        assertEquals("%PDF2 second edition", File(dao.getDocumentById(doc.id)!!.uriString).readText())

        // Deleted on the phone, it does not come back, whatever else is there.
        repository.deleteDocument(dao.getDocumentById(doc.id)!!)
        engine.runOnce()
        assertEquals(listOf("Other"), documents().map { it.title })
    }

    @Test
    fun aPcFileThatIsALockedDocumentHere_getsNoOpenCopyBesideIt() = runBlocking {
        val doc = addDocument("Secret", "%PDF1 secret")
        lock(doc, null)
        pc.put("f1", "Secret.pdf", "%PDF1 secret")
        engine.runOnce()
        assertEquals(listOf(doc.id), documents().map { it.id })
        assertEquals(doc.id, syncDao.find("PC_PDF", "f1")!!.linkedDocId)
        assertTrue(pc.uploads.isEmpty())
    }

    @Test
    fun pcFile_deletedOnThePhone_staysDeleted() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        repository.deleteDocument(documents().single())
        pc.put("f1", "Book.pdf", "%PDF1 changed")
        assertEquals(0, engine.runOnce().downloaded)
        assertTrue(documents().isEmpty())
    }

    @Test
    fun pcFile_renamedOnThePc_isLinkedToTheSameDocument() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        val doc = documents().single()
        pc.remove("f1")
        pc.put("f2", "Novel.pdf", "%PDF1 book")
        assertEquals(0, engine.runOnce().downloaded)
        assertEquals(doc.id, syncDao.find("PC_PDF", "f2")!!.linkedDocId)

        pc.put("f2", "Novel.pdf", "%PDF1 edited")
        engine.runOnce()
        assertEquals("%PDF1 edited", File(documents().single().uriString).readText())
    }

    @Test
    fun pcCopies_shareADocument_untilOneChanges() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        pc.put("f2", "Book copy.pdf", "%PDF1 book")
        engine.runOnce()
        assertEquals(1, documents().size)
        pc.put("f2", "Book copy.pdf", "%PDF1 edited")
        engine.runOnce()
        assertEquals(setOf("%PDF1 book", "%PDF1 edited"), documents().map { File(it.uriString).readText() }.toSet())
    }

    @Test
    fun unreadablePcFile_isTriedOncePerVersion() = runBlocking {
        pc.put("f1", "Locked.pdf", "locked with a password")
        pc.put("f2", "Broken.pdf", "garbage")
        pc.put("f3", "Good.pdf", "%PDF1 good")
        assertEquals(1, engine.runOnce().downloaded)
        assertEquals(listOf("Good"), documents().map { it.title })
        engine.runOnce()
        assertEquals(listOf("f1", "f2", "f3"), pc.downloads)

        pc.put("f1", "Locked.pdf", "%PDF1 open now")
        assertEquals(1, engine.runOnce().downloaded)
        // An unreadable new version does not touch the document.
        pc.put("f1", "Locked.pdf", "locked again")
        engine.runOnce()
        engine.runOnce()
        assertEquals(5, pc.downloads.size)
        assertEquals(setOf("%PDF1 good", "%PDF1 open now"), documents().map { File(it.uriString).readText() }.toSet())
    }

    @Test
    fun pcFile_ofADocumentLockedOnThePhone_waitsForTheUnlock() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        lock(documents().single(), null)
        pc.put("f1", "Book.pdf", "%PDF1 edited")
        engine.runOnce()
        assertEquals("%PDF1 book", File(documents().single().uriString).readText())
        assertEquals(1, pc.downloads.size)
        repository.removeDocumentLock(documents().single())
        engine.runOnce()
        assertEquals("%PDF1 edited", File(documents().single().uriString).readText())
    }

    @Test
    fun pcFile_tooLargeIsSkipped_andALongNameIsNot() = runBlocking {
        pc.put("big", "Big.pdf", "%PDF1 big", size = 524_288_001L)
        val longName = "م".repeat(240)
        pc.put("long", "$longName.pdf", "%PDF1 long")
        assertEquals(1, engine.runOnce().downloaded)
        assertEquals(listOf("long"), pc.downloads)
        val doc = documents().single()
        assertEquals(longName, doc.title)
        assertTrue(File(doc.uriString).name.toByteArray().size < 255)
    }

    @Test
    fun stagingFilesLeftByACrash_areRemoved() = runBlocking {
        val library = File(context.filesDir, "pdfs").apply { mkdirs() }
        val left = File(library, ".pc-sync-123.part").apply { writeText("half") }
        val other = File(library, "Mine.part").apply { writeText("x") }
        engine.runOnce()
        assertFalse(left.exists())
        assertTrue(other.exists())
    }

    @Test
    fun pcFile_deletedOnThePhoneThenRenamedOnThePc_staysDeleted() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        val doc = documents().single()
        repository.deleteDocument(doc)
        pc.remove("f1")
        pc.put("f2", "Novel.pdf", "%PDF1 book")
        assertEquals(0, engine.runOnce().downloaded)
        assertEquals(listOf("f1"), pc.downloads)
        assertEquals(doc.id, syncDao.find("PC_PDF", "f2")!!.linkedDocId)
        assertTrue(documents().isEmpty())
    }

    @Test
    fun failingPull_waitsLongerEachTime_upToAnHour_andBlocksNothing() = runBlocking {
        pc.put("bad", "Bad.pdf", "%PDF1 bad")
        pc.put("good", "Good.pdf", "%PDF1 good")
        pc.beforeDownload = { if (it == "bad") throw OutOfMemoryError() else true }
        assertEquals(1, engine.runOnce().downloaded)
        assertNull(syncDao.find("PC_PDF", "bad"))
        pc.downloads.clear()

        for ((tries, minutes) in listOf(1, 2, 4, 8, 16, 32, 60, 60).withIndex()) {
            clock += minutes * 60_000L - 1
            engine.runOnce()
            assertEquals("still waiting for $minutes minutes", tries, pc.downloads.size)
            clock += 1
            engine.runOnce()
            assertEquals("tried after $minutes minutes", tries + 1, pc.downloads.size)
        }
    }

    @Test
    fun failedPull_isTriedAtOnce_forANewVersionOrAManualSync() = runBlocking {
        pc.put("bad", "Bad.pdf", "%PDF1 bad")
        pc.beforeDownload = { false }
        repeat(4) {
            engine.runOnce()
            clock += 60 * 60_000L
        }
        engine.runOnce()
        assertEquals(5, pc.downloads.size)

        // A new version starts over with the short wait.
        pc.put("bad", "Bad.pdf", "%PDF1 changed")
        engine.runOnce()
        clock += 60_000L
        engine.runOnce()
        assertEquals(7, pc.downloads.size)

        engine.runOnce()
        assertEquals(7, pc.downloads.size)
        pc.beforeDownload = { true }
        assertEquals(1, engine.runOnce(manual = true).downloaded)
    }

    @Test
    fun pcGoneDuringDownload_isNotTheFilesFault() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        pc.beforeDownload = { pc.status = PcStatus.UNREACHABLE; false }
        assertFalse(engine.runOnce().reachable)
        pc.status = PcStatus.OK
        pc.beforeDownload = { true }
        assertEquals(1, engine.runOnce().downloaded)
    }

    @Test
    fun documentLockedDuringItsDownload_isReplacedAfterTheUnlock() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        engine.runOnce()
        val doc = documents().single()
        pc.put("f1", "Book.pdf", "%PDF1 edited")
        pc.beforeDownload = { lock(doc, null); true }
        assertEquals(0, engine.runOnce().downloaded)
        assertEquals("%PDF1 book", File(doc.uriString).readText())
        pc.beforeDownload = { true }
        repository.removeDocumentLock(doc)
        assertEquals(1, engine.runOnce().downloaded)
        assertEquals("%PDF1 edited", File(doc.uriString).readText())
    }

    @Test
    fun cancelledPass_recordsNothing() = runBlocking {
        addDocument("A")
        addDocument("B")
        pc.put("f1", "Book.pdf", "%PDF1 book")

        suspend fun cancelAt(reached: CompletableDeferred<Unit>) {
            val pass = async { engine.runOnce() }
            reached.await()
            val before = syncDao.all()
            pass.cancel()
            assertThrows(CancellationException::class.java) { runBlocking { pass.await() } }
            pass.join()
            assertEquals(before, syncDao.all())
        }

        val uploading = CompletableDeferred<Unit>()
        pc.answer = { uploading.complete(Unit); awaitCancellation() }
        cancelAt(uploading)
        assertEquals(1, pc.uploads.size)

        val downloading = CompletableDeferred<Unit>()
        pc.answer = { UploadResult.SAVED }
        pc.beforeDownload = { downloading.complete(Unit); awaitCancellation() }
        cancelAt(downloading)
        assertNull(syncDao.find("PC_PDF", "f1"))

        // It did not count as a failure of the file either.
        pc.beforeDownload = { true }
        assertEquals(1, engine.runOnce().downloaded)
    }

    // What the screen shows

    @Test
    fun switchedOff_onlyAManualPassSyncs_andARemovedLinkStaysBlocked() = runBlocking {
        addDocument("A")
        addDocument("B")
        pc.put("f1", "Book.pdf", "%PDF1 book")
        prefs.setPcSyncEnabled(false)
        assertEquals(SyncOutcome(0, 0, 0, reachable = false, unauthorized = false), engine.runOnce())
        assertTrue(pc.uploads.isEmpty())
        assertEquals(SyncOutcome(2, 1, 0, reachable = true, unauthorized = false), engine.runOnce(manual = true))

        prefs.setPcRevoked("token")
        addDocument("C")
        assertEquals(SyncOutcome(0, 0, 0, reachable = false, unauthorized = false), engine.runOnce(manual = true))
        assertEquals(2, pc.uploads.size)
    }

    @Test
    fun switchingOffDuringAPass_stopsABackgroundOne_butNotAManualOne() = runBlocking {
        addDocument("A")
        addDocument("B")
        pc.answer = { runBlocking { prefs.setPcSyncEnabled(false) }; UploadResult.SAVED }
        assertEquals(1, engine.runOnce().uploaded)

        prefs.setPcSyncEnabled(true)
        addDocument("C")
        pc.uploads.clear()
        assertEquals(2, engine.runOnce(manual = true).uploaded)
    }

    @Test
    fun progress_isToldAfterEachItem() = runBlocking {
        addDocument("A")
        addDocument("B")
        addDocument("C")
        pc.answer = { if (it.title == "B") UploadResult.BUSY else UploadResult.SAVED }
        val told = mutableListOf<Pair<Int, Int>>()
        engine.runOnce(manual = true) { sent, total -> told += sent to total }
        assertEquals(listOf(0 to 3, 1 to 3, 1 to 3, 2 to 3), told)
    }

    @Test
    fun unlink_doesNotWaitForThePc() = runBlocking {
        val answer = CompletableDeferred<PcEndpoint?>()
        val slow = PcSyncEngine(
            context, repository, dao, syncDao, prefs,
            clientFactory = { _, _ -> pc },
            findEndpoint = { _, _ -> answer.await() },
            content = PcSyncContent(context, repository, dao) { _, _, target -> render(target) },
            backoff = RetryBackoff { clock },
            uploadBackoff = RetryBackoff { clock },
            outOfMemory = mutableSetOf(),
            background = CoroutineScope(Dispatchers.Unconfined)
        )
        withTimeout(5_000) { slow.unlink() }
        assertNull(prefs.pcLinkFlow.first())
        assertEquals(0, pc.unpaired)
        answer.complete(PcEndpoint("192.168.1.5", 53317))
        assertEquals(1, pc.unpaired)
    }

    @Test
    fun aPassThatReachesThePc_recordsItsTime_untilTheLinkChanges() = runBlocking {
        assertNull(prefs.pcLastSyncFlow.first())
        found = null
        engine.runOnce()
        found = PcEndpoint("192.168.1.5", 53317)
        pc.status = PcStatus.UNREACHABLE
        engine.runOnce()
        pc.status = PcStatus.UNAUTHORIZED
        engine.runOnce()
        assertNull(prefs.pcLastSyncFlow.first())

        prefs.setPcLink(link)
        pc.status = PcStatus.OK
        val before = System.currentTimeMillis()
        engine.runOnce()
        assertTrue(prefs.pcLastSyncFlow.first()!! >= before)
        engine.unlink()
        assertNull(prefs.pcLastSyncFlow.first())
    }

    @Test
    fun checkingThePc_saysWhetherItAnswers_andNoticesARemovedLink() = runBlocking {
        assertEquals(PcStatus.OK, engine.checkPc())
        found = null
        assertEquals(PcStatus.UNREACHABLE, engine.checkPc())
        found = PcEndpoint("192.168.1.5", 53317)
        pc.status = PcStatus.UNAUTHORIZED
        assertEquals(PcStatus.UNAUTHORIZED, engine.checkPc())
        assertTrue(prefs.pcLinkFlow.first()!!.revoked)
    }

    // Pairing

    @Test
    fun pairing_baselinesExistingItems() = runBlocking {
        engine.unlink()
        addDocument("Old 1")
        addDocument("Old 2")
        TestHttpsServer().use { server ->
            server.handler = { exchange, _ -> exchange.reply(200, """{"deviceId":"d","token":"new","pcName":"Desk"}""") }
            val payload = PairingPayload("Desk", listOf("127.0.0.1"), server.port, server.fingerprint, "code")
            assertEquals(PairResult.PAIRED, engine.pairWith(payload, "Phone"))
            assertEquals("new", prefs.pcLinkFlow.first()!!.deviceToken)

            server.handler = { exchange, _ -> exchange.reply(403) }
            assertEquals(PairResult.CODE_REFUSED, engine.pairWith(payload, "Phone"))
            assertEquals("new", prefs.pcLinkFlow.first()!!.deviceToken)
        }
        pc.put("f1", "Waiting.pdf", "%PDF1 waiting")
        assertEquals(SyncOutcome(0, 1, 0, reachable = true, unauthorized = false), engine.runOnce())
        addDocument("New")
        assertEquals(1, engine.runOnce().uploaded)
        assertEquals("New", pc.uploads.single().title)

        engine.queueAllExisting()
        engine.runOnce()
        assertEquals(listOf("New", "Old 1", "Old 2", "New"), pc.uploads.map { it.title })
    }

    /** An engine whose unpair requests really go out. */
    private fun realClientEngine(syncDao: SyncDao = this.syncDao) = PcSyncEngine(
        context, repository, dao, syncDao, prefs,
        clientFactory = { link, endpoint -> PcSyncClient(link, endpoint) },
        findEndpoint = { _, _ -> found },
        content = PcSyncContent(context, repository, dao) { _, _, target -> render(target) },
        backoff = RetryBackoff { clock },
            uploadBackoff = RetryBackoff { clock },
        outOfMemory = mutableSetOf(),
        background = CoroutineScope(Dispatchers.Unconfined)
    )

    private fun TestHttpsServer.pairingAnswers(token: String, onDelete: (HttpExchange) -> Unit = { it.reply(200) }) {
        handler = { exchange, request ->
            if (request.method == "DELETE") onDelete(exchange)
            else exchange.reply(200, """{"deviceId":"d","token":"$token","pcName":"Desk"}""")
        }
    }

    private fun TestHttpsServer.payload() = PairingPayload("Desk", listOf("127.0.0.1"), port, fingerprint, "code")

    private fun TestHttpsServer.unpairs() =
        requests.filter { it.method == "DELETE" }.map { it.path to it.header("Authorization") }

    @Test
    fun pairingAgainWithTheSamePc_removesTheOldPairingThere() = runBlocking {
        TestHttpsServer().use { server ->
            prefs.setPcLink(link.copy(fingerprintHex = server.fingerprint, revoked = true))
            server.pairingAnswers("new")
            assertEquals(PairResult.PAIRED, realClientEngine().pairWith(server.payload(), "Phone"))
            assertEquals(listOf("/v1/pair" to "Bearer token"), server.unpairs())
            assertEquals("new", prefs.pcLinkFlow.first()!!.deviceToken)
        }
    }

    @Test
    fun pairing_withoutWifi_doesNotConnect() = runBlocking {
        TestHttpsServer().use { server ->
            server.pairingAnswers("new")
            addNetwork(context, NetworkCapabilities.TRANSPORT_CELLULAR)
            assertEquals(PairResult.UNREACHABLE, engine.pairWith(server.payload(), "Phone"))
            assertTrue(server.requests.isEmpty())
            assertEquals(link, prefs.pcLinkFlow.first())
        }
    }

    @Test
    fun pairingWithAnotherPc_orWithTheSameToken_removesNothing() = runBlocking {
        TestHttpsServer().use { server ->
            server.pairingAnswers("new") // The old link is to a PC with another fingerprint.
            assertEquals(PairResult.PAIRED, realClientEngine().pairWith(server.payload(), "Phone"))
            assertEquals(PairResult.PAIRED, realClientEngine().pairWith(server.payload(), "Phone"))
            assertEquals(emptyList<Any>(), server.unpairs())
        }
    }

    @Test
    fun pairingWithThePcsNewCertificate_replacesTheLink() = runBlocking {
        TestHttpsServer().use { server ->
            server.pairingAnswers("new")
            found = null // The old certificate is not there any more.
            assertEquals(PcStatus.UNREACHABLE, engine.checkPc())
            assertEquals(PairResult.PAIRED, engine.pairWith(server.payload(), "Phone"))
            val now = prefs.pcLinkFlow.first()!!
            assertEquals(server.fingerprint to "new", now.fingerprintHex to now.deviceToken)
        }
    }

    @Test
    fun oldPairingThatCannotBeRemoved_doesNotUndoOrHoldUpTheNewOne() = runBlocking {
        TestHttpsServer().use { server ->
            prefs.setPcLink(link.copy(fingerprintHex = server.fingerprint))
            server.pairingAnswers("new") { Thread.sleep(20_000) }
            val started = System.nanoTime()
            assertEquals(PairResult.PAIRED, realClientEngine().pairWith(server.payload(), "Phone"))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 10_000)
            assertEquals(1, server.unpairs().size)
            assertEquals("new", prefs.pcLinkFlow.first()!!.deviceToken)
        }
    }

    @Test
    fun pairingCancelledWhileItIsStored_isStoredWhole() = runBlocking {
        addDocument("Waiting")
        engine.runOnce()
        lateinit var pairing: Job
        val cancellingDao = object : SyncDao by syncDao {
            override suspend fun replacePhoneItems(baseline: List<SyncItemEntity>) {
                syncDao.replacePhoneItems(baseline)
                pairing.cancel() // The screen that asked for it is left.
            }
        }
        TestHttpsServer().use { server ->
            server.pairingAnswers("new")
            pairing = launch(start = CoroutineStart.LAZY) {
                realClientEngine(cancellingDao).pairWith(server.payload(), "Phone")
            }
            pairing.join()
        }
        assertEquals("new", prefs.pcLinkFlow.first()!!.deviceToken)
    }

    @Test
    fun everyPairing_startsFromWhatIsThere_andAFailedOneChangesNothing() = runBlocking {
        pc.put("f1", "Book.pdf", "%PDF1 book")
        val sent = addDocument("Sent")
        engine.runOnce()
        pc.status = PcStatus.UNAUTHORIZED
        addDocument("Waiting")
        val image = gallery.add("scan.jpg", "x")
        syncDao.edit("IMAGE", image.toString())
        pc.answer = { UploadResult.UNAUTHORIZED }
        assertTrue(engine.runOnce().unauthorized)
        repository.renameDocument(sent.id, "Sent, renamed")
        addDocument("While revoked")
        val before = syncDao.all()

        TestHttpsServer().use { server ->
            val payload = PairingPayload("Desk", listOf("127.0.0.1"), server.port, server.fingerprint, "code")
            server.handler = { exchange, _ -> exchange.reply(403) }
            assertEquals(PairResult.CODE_REFUSED, engine.pairWith(payload, "Phone"))
            assertEquals(before, syncDao.all())
            assertEquals(link.copy(revoked = true), prefs.pcLinkFlow.first())

            server.handler = { exchange, _ -> exchange.reply(200, """{"deviceId":"d","token":"new","pcName":"Desk"}""") }
            assertEquals(PairResult.PAIRED, engine.pairWith(payload, "Phone"))
        }
        assertTrue(prefs.pcLinkFlow.first()!!.isActive)
        val states = syncDao.all().groupBy { it.state }.mapValues { (_, rows) -> rows.size }
        assertEquals(mapOf("BASELINE" to 4, "FROM_PC" to 1, "SYNCED" to 1), states)
        assertEquals("book of the PC", 1, syncDao.all().count { it.kind == "PC_PDF" })

        pc.status = PcStatus.OK
        pc.answer = { UploadResult.SAVED }
        pc.uploads.clear()
        assertEquals(SyncOutcome(0, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertTrue(pc.uploads.isEmpty())
    }

    // Images

    private fun page(name: String): ScannedPageItem {
        val file = File(folder.root, "$name.png")
        val bitmap = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ScannedPageItem(id = name, uri = Uri.fromFile(file), filterMode = ScanFilterMode.ORIGINAL)
    }

    @Test
    fun savedImages_areSentOnlyWhenLinked_andOlderOnesOnRequest() = runBlocking {
        prefs.setPcLink(null)
        assertEquals(1, repository.saveScanImagesToGallery("before", listOf(page("p0"))))
        assertTrue(syncDao.all().isEmpty())
        prefs.setPcLink(link)
        assertEquals(2, repository.saveScanImagesToGallery("scan", listOf(page("p1"), page("p2"))))
        assertEquals(2, syncDao.pendingCount())

        assertEquals(2, engine.runOnce().uploaded)
        assertEquals(listOf("scan_1.jpg", "scan_2.jpg"), pc.uploads.map { it.title })
        val key = syncDao.all().first().localKey
        assertTrue(key, key.startsWith("content://media/"))
        assertEquals("image", pc.uploads[0].kind)
        assertEquals(sha256Hex(key), pc.uploads[0].itemKey)
        assertEquals(sha256Hex(File(gallery.folder, "2")), pc.uploads[0].sha256)
        assertEquals(emptyList<String>(), cache.list()!!.toList())
        assertEquals(0, engine.runOnce().uploaded)

        engine.queueAllExisting()
        assertEquals(3, syncDao.all().size)
        engine.runOnce()
        assertEquals(1, pc.uploads.count { it.title == "before_1.jpg" })
    }

    @Test
    fun savedImage_isRegisteredBeforeTheNextOneIsSaved() = runBlocking {
        val registered = mutableListOf<Int>()
        gallery.onInsert = { registered.add(runBlocking { syncDao.pendingCount() }) }
        assertEquals(3, repository.saveScanImagesToGallery("scan", listOf(page("p1"), page("p2"), page("p3"))))
        assertEquals(listOf(0, 1, 2), registered)

        // A registry that cannot be written does not change what the user is told.
        gallery.onInsert = {}
        database.openHelper.writableDatabase.execSQL("DROP TABLE sync_items")
        assertEquals(1, repository.saveScanImagesToGallery("scan", listOf(page("p4"))))
    }

    @Test
    fun imageByPath_isSent_andADeletedImageIsForgotten() = runBlocking {
        val file = folder.newFile("scan_9.jpg").apply { writeText("jpeg") }
        syncDao.edit("IMAGE", file.absolutePath)
        val gone = gallery.add("gone.jpg", "x")
        syncDao.edit("IMAGE", gone.toString())
        gallery.delete(gone)
        assertEquals(SyncOutcome(1, 0, 0, reachable = true, unauthorized = false), engine.runOnce())
        assertEquals("scan_9.jpg", pc.uploads.single().title)
        assertTrue(file.exists())
        assertEquals(1, syncDao.all().size)
    }
}

package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.DocumentLockedException
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.UnreadablePdfException
import com.example.pdf.PdfEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** Where the PC's files end up in the library folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class SyncedDocumentFilesTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: FolioDatabase
    private lateinit var repository: PdfRepository
    private val dao get() = database.pdfDao()

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        repository = PdfRepository(context, dao, database.syncDao(), database.driveBackupDao())
    }

    @After
    fun tearDown() = database.close()

    private fun received(text: String) = File(context.cacheDir, "received.pdf").apply { writeText(text) }

    private suspend fun import(title: String, text: String): PdfDocumentEntity =
        repository.importSyncedPdf(received(text), title, "id of $title", "sha").getOrThrow()

    @Test
    fun import_neverTakesANameTheAppHasChosen() = runBlocking {
        // An import by the user picks its file name, then takes a while to write it.
        val chosen = PdfEngine.uniquePdfFile(context, "Report")
        val doc = import("Report", "%PDF1 from the PC")
        chosen.writeText("%PDF1 from the user")
        assertNotEquals(chosen.absolutePath, doc.uriString)
        assertEquals("%PDF1 from the PC", File(doc.uriString).readText())
        assertEquals("Report", doc.title)
    }

    @Test
    fun share_showsTheTitle_notTheStoredName() = runBlocking {
        val doc = import("تقرير", "%PDF1 x")
        assertEquals("تقرير.pdf", PdfEngine.sharedFileName(doc))
        val own = doc.copy(title = "Other", uriString = File(context.filesDir, "pdfs/Report_1.pdf").path)
        assertEquals("Report_1.pdf", PdfEngine.sharedFileName(own))
    }

    @Test
    fun replace_failedRename_keepsTheOldFile() = runBlocking {
        val doc = import("Book", "%PDF1 old")
        val result = repository.replaceDocumentFile(doc.id, received("%PDF2 new")) { _, _ -> false }
        assertTrue(result.exceptionOrNull() is IOException)
        assertUnchanged(doc)
    }

    @Test
    fun replace_unreadableFile_keepsTheOldFile() = runBlocking {
        val doc = import("Book", "%PDF1 old")
        assertTrue(repository.replaceDocumentFile(doc.id, received("junk")).exceptionOrNull() is UnreadablePdfException)
        assertUnchanged(doc)
    }

    @Test
    fun replace_lockedDocument_isRefused() = runBlocking {
        val doc = import("Book", "%PDF1 old")
        dao.updateDocumentLock(doc.id, isLocked = true, lockHash = "h", protectedExportPath = "p")
        assertTrue(repository.replaceDocumentFile(doc.id, received("%PDF2 new")).exceptionOrNull() is DocumentLockedException)
        assertUnchanged(doc.copy(isLocked = true, lockHash = "h", protectedExportPath = "p"))
    }

    private suspend fun assertUnchanged(doc: PdfDocumentEntity) {
        assertEquals("%PDF1 old", File(doc.uriString).readText())
        assertEquals(doc, dao.getDocumentById(doc.id))
        assertEquals(listOf(File(doc.uriString).name), File(doc.uriString).parentFile!!.list()!!.toList())
        assertEquals(listOf(File(doc.thumbnailPath!!).name), File(context.filesDir, "thumbnails").list()!!.toList())
    }
}

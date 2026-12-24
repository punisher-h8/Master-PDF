package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.sync.SyncItemEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The upgrade to version 6 must keep the user's library. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FolioDatabaseMigrationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun migration5To6_keepsLibrary_andAddsSyncItems() = runBlocking {
        createVersion5Database("v5.db")

        // No destructive fallback: a missing or wrong migration throws instead of wiping the data.
        val database = Room.databaseBuilder(context, FolioDatabase::class.java, "v5.db")
            .addMigrations(*FolioDatabase.MIGRATIONS)
            .build()
        try {
            val db = database.openHelper.writableDatabase
            fun rows(sql: String): List<String> = db.query(sql).use { cursor ->
                generateSequence { if (cursor.moveToNext()) cursor else null }
                    .map { row -> (0 until row.columnCount).joinToString("|") { row.getString(it) } }
                    .toList()
            }
            assertEquals(6, db.version)
            assertEquals(listOf("2|Work"), rows("SELECT id, name FROM pdf_folders"))
            assertEquals(
                listOf("7|Contract|file:///contract.pdf|2"),
                rows("SELECT id, title, uriString, folderId FROM pdf_documents")
            )
            assertEquals(
                listOf("7|0|strokes"),
                rows("SELECT documentId, pageIndex, strokesPayload FROM pdf_annotations")
            )
            assertEquals(
                listOf("3|7|0|Start|note"),
                rows("SELECT id, documentId, pageIndex, label, note FROM pdf_bookmarks")
            )
            assertEquals(
                listOf("4|Mine|signature strokes"),
                rows("SELECT id, name, strokesPayload FROM saved_signatures")
            )

            val dao = database.syncDao()
            assertEquals(emptyList<SyncItemEntity>(), dao.all())
            assertNull(dao.find("PDF", "7"))

            dao.upsert(SyncItemEntity(kind = "PDF", localKey = "7", fingerprint = null, sentSha256 = null, state = "PENDING"))
            dao.upsert(SyncItemEntity(kind = "IMAGE", localKey = "7", fingerprint = "f", sentSha256 = null, state = "PENDING"))
            dao.upsert(SyncItemEntity(kind = "PC_PDF", localKey = "x", fingerprint = null, sentSha256 = "s", state = "PENDING", linkedDocId = 7))
            assertEquals(3, dao.all().size)
            assertEquals(2, dao.pendingCount())

            val synced = dao.find("PDF", "7")!!.copy(state = "SYNCED", fingerprint = "f2")
            dao.upsert(synced)
            assertEquals(synced, dao.find("PDF", "7"))
            assertEquals(3, dao.all().size)
            assertEquals(1, dao.pendingCount())

            // Unlinking forgets what the phone sent, not what came from the PC.
            dao.upsert(SyncItemEntity(kind = "PDF", localKey = "8", fingerprint = "f", sentSha256 = "s", state = "FROM_PC"))
            dao.forgetPhoneItems()
            assertEquals(setOf("PC_PDF" to "x", "PDF" to "8"), dao.all().map { it.kind to it.localKey }.toSet())
        } finally {
            database.close()
        }
    }

    /** A database as version 5 of the app left it: the SQL Room generated for that version. */
    private fun createVersion5Database(name: String) {
        val file = context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            VERSION_5_SCHEMA.forEach(db::execSQL)
            db.execSQL("INSERT INTO pdf_folders (id, name, colorArgb, createdAt) VALUES (2, 'Work', 0, 1)")
            db.execSQL(
                "INSERT INTO pdf_documents (id, title, uriString, isLocalFile, fileSizeBytes, pageCount, " +
                    "lastReadPage, isFavorite, sourceType, folderId, tags, isLocked, createdAt, lastOpenedAt) " +
                    "VALUES (7, 'Contract', 'file:///contract.pdf', 1, 10, 1, 0, 0, 'IMPORTED', 2, '', 0, 1, 1)"
            )
            db.execSQL(
                "INSERT INTO pdf_annotations (documentId, pageIndex, strokesPayload, updatedAt) " +
                    "VALUES (7, 0, 'strokes', 1)"
            )
            db.execSQL(
                "INSERT INTO pdf_bookmarks (id, documentId, pageIndex, label, note, createdAt) " +
                    "VALUES (3, 7, 0, 'Start', 'note', 1)"
            )
            db.execSQL(
                "INSERT INTO saved_signatures (id, name, strokesPayload, createdAt) " +
                    "VALUES (4, 'Mine', 'signature strokes', 1)"
            )
            db.version = 5
        }
    }

    private companion object {
        val VERSION_5_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `pdf_documents` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `uriString` TEXT NOT NULL, `isLocalFile` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `pageCount` INTEGER NOT NULL, `lastReadPage` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `sourceType` TEXT NOT NULL, `thumbnailPath` TEXT, `cloudProjectId` TEXT, `editableBody` TEXT, `subtitle` TEXT, `folderId` INTEGER, `tags` TEXT NOT NULL, `isLocked` INTEGER NOT NULL, `lockHash` TEXT, `protectedExportPath` TEXT, `createdAt` INTEGER NOT NULL, `lastOpenedAt` INTEGER NOT NULL, `reminderAt` INTEGER)",
            "CREATE TABLE IF NOT EXISTS `pdf_bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `documentId` INTEGER NOT NULL, `pageIndex` INTEGER NOT NULL, `label` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`documentId`) REFERENCES `pdf_documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_pdf_bookmarks_documentId` ON `pdf_bookmarks` (`documentId`)",
            "CREATE TABLE IF NOT EXISTS `pdf_annotations` (`documentId` INTEGER NOT NULL, `pageIndex` INTEGER NOT NULL, `strokesPayload` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`documentId`, `pageIndex`), FOREIGN KEY(`documentId`) REFERENCES `pdf_documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_pdf_annotations_documentId` ON `pdf_annotations` (`documentId`)",
            "CREATE TABLE IF NOT EXISTS `pdf_folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `parentFolderId` INTEGER)",
            "CREATE TABLE IF NOT EXISTS `saved_signatures` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `strokesPayload` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '5f38a0cc8963efecfe66d7524caa483d')"
        )
    }
}

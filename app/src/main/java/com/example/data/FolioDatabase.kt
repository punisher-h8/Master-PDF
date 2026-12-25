package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.drive.DriveBackupDao
import com.example.drive.DriveBackupEntity
import com.example.sync.SyncDao
import com.example.sync.SyncItemEntity

@Database(
    entities = [
        PdfDocumentEntity::class,
        PdfBookmarkEntity::class,
        PdfAnnotationEntity::class,
        PdfFolderEntity::class,
        SavedSignatureEntity::class,
        SyncItemEntity::class,
        DriveBackupEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class FolioDatabase : RoomDatabase() {
    abstract fun pdfDao(): PdfDao
    abstract fun syncDao(): SyncDao
    abstract fun driveBackupDao(): DriveBackupDao

    companion object {
        @Volatile
        private var INSTANCE: FolioDatabase? = null

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `drive_backups` (
                        `uid` TEXT NOT NULL,
                        `projectId` TEXT NOT NULL,
                        `documentId` INTEGER NOT NULL,
                        `fingerprint` TEXT,
                        `driveFileId` TEXT,
                        `confirmedMd5` TEXT,
                        `lockHash` TEXT,
                        `state` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`uid`, `projectId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `localKey` TEXT NOT NULL,
                        `fingerprint` TEXT,
                        `sentSha256` TEXT,
                        `state` TEXT NOT NULL,
                        `linkedDocId` INTEGER,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_items_kind_localKey` " +
                        "ON `sync_items` (`kind`, `localKey`)"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `reminderAt` INTEGER DEFAULT NULL")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `pdf_folders` ADD COLUMN `parentFolderId` INTEGER DEFAULT NULL")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pdf_folders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `colorArgb` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_signatures` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `strokesPayload` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `folderId` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `tags` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `isLocked` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `lockHash` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `pdf_documents` ADD COLUMN `protectedExportPath` TEXT DEFAULT NULL")
            }
        }

        // Internal for the migration test. Must stay below the migrations it lists.
        internal val MIGRATIONS = arrayOf(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

        fun getInstance(context: Context): FolioDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FolioDatabase::class.java,
                    "master_pdf_database"
                )
                    .addMigrations(*MIGRATIONS)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

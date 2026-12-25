package com.example.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.example.cloud.CloudPdfProject
import com.example.cloud.isFakeTextPdf
import com.example.cloud.isOwnText
import com.example.cloud.wasEditedSinceMadeUp
import com.example.drive.DriveBackupDao
import com.example.drive.DriveBackupScheduler
import com.example.drive.BackupState
import com.example.drive.DriveFile
import com.example.drive.DriveLocalFileException
import com.example.drive.DriveSession
import com.example.drive.LocalPdf
import com.example.drive.unlinkedKey
import com.example.drive.fileFingerprint
import com.example.ocr.PdfArabicOcrEngine
import com.example.ocr.ocrExtractText
import com.example.pdf.PdfCompareEngine
import com.example.pdf.PdfDiffLine
import com.example.reminder.DocumentReminderScheduler
import com.example.pdf.PdfDigitalSignatureEngine
import com.example.pdf.PdfEngine
import com.example.pdf.PdfFormEngine
import com.example.pdf.PdfFormField
import com.example.pdf.PdfSecurityAndToolsEngine
import com.example.pdf.PdfWordExportEngine
import com.example.sync.PcSyncScheduler
import com.example.sync.SyncDao
import com.example.sync.moveIntoPlace
import com.example.sync.pdfFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Android cannot open the PDF: it is damaged or needs a password. */
class UnreadablePdfException : Exception("The PDF cannot be read")

/** The document is locked with a password, and its protected copy cannot be made again without it. */
class DocumentLockedException : Exception("The document is locked")

class PdfRepository(
    private val context: Context,
    private val dao: PdfDao,
    private val syncDao: SyncDao = FolioDatabase.getInstance(context).syncDao(),
    private val driveDao: DriveBackupDao = FolioDatabase.getInstance(context).driveBackupDao()
) {
    val allDocuments: Flow<List<PdfDocumentEntity>> = dao.observeAllDocuments()
    val allBookmarks: Flow<List<BookmarkWithDocument>> = dao.observeAllBookmarksWithDocuments()
    val allFolders: Flow<List<PdfFolderEntity>> = dao.observeAllFolders()
    val allSignatures: Flow<List<SavedSignatureEntity>> = dao.observeAllSignatures()

    fun observeDocument(documentId: Long): Flow<PdfDocumentEntity?> = dao.observeDocumentById(documentId)
    fun observeBookmarks(documentId: Long): Flow<List<PdfBookmarkEntity>> = dao.observeBookmarksForDocument(documentId)
    fun observeAnnotations(documentId: Long): Flow<List<PdfAnnotationEntity>> = dao.observeAnnotationsForDocument(documentId)

    private suspend fun insertDocument(entity: PdfDocumentEntity): Long =
        dao.insertDocument(entity).also {
            keepForUser(it)
            PcSyncScheduler.requestSoon(context)
        }

    /** The library is shared: what a signed-in user adds must not end up in the account of the next one. */
    private suspend fun keepForUser(documentId: Long) {
        DriveSession.current()?.let { driveDao.keepFor(it.uid, documentId) }
    }

    /**
     * Remembers an image just saved to the gallery for the PC. Without a paired PC nothing is recorded.
     * Blocks the exporting thread, so that an export that is cut short leaves no saved image out.
     */
    private fun registerSavedImage(key: String) {
        try {
            runBlocking {
                if (AppPreferencesRepository(context).pcLinkFlow.first() == null) return@runBlocking
                syncDao.edit("IMAGE", key) { it.copy(state = "PENDING") }
                PcSyncScheduler.requestSoon(context)
            }
        } catch (e: Exception) {
            // The image is in the gallery, which is what the user asked for.
            Log.w("PdfRepository", "Saved image not registered: ${e.javaClass.simpleName}")
        }
    }

    suspend fun getDocumentById(documentId: Long): PdfDocumentEntity? = withContext(Dispatchers.IO) {
        dao.getDocumentById(documentId)
    }

    suspend fun getMostRecentlyOpenedDocument(): PdfDocumentEntity? = withContext(Dispatchers.IO) {
        dao.getMostRecentlyOpenedDocument()
    }

    suspend fun getDocumentByCloudId(cloudProjectId: String): PdfDocumentEntity? = withContext(Dispatchers.IO) {
        dao.getDocumentByCloudId(cloudProjectId)
    }

    /** Sets (or, with null, clears) [documentId]'s reminder time and (re)schedules the notification. */
    suspend fun setDocumentReminder(documentId: Long, reminderAt: Long?) = withContext(Dispatchers.IO) {
        dao.setReminder(documentId, reminderAt)
        val doc = dao.getDocumentById(documentId)
        if (reminderAt != null && doc != null) {
            DocumentReminderScheduler.schedule(context, documentId, doc.title, reminderAt)
        } else {
            DocumentReminderScheduler.cancel(context, documentId)
        }
    }

    suspend fun linkCloudProjectId(localDocId: Long, cloudProjectId: String) = withContext(Dispatchers.IO) {
        dao.updateCloudProjectId(localDocId, cloudProjectId)
    }

    suspend fun getAllStrokesMap(documentId: Long): Map<Int, List<InkStroke>> = withContext(Dispatchers.IO) {
        dao.getAnnotationsForDocument(documentId).associate { entity ->
            entity.pageIndex to StrokeSerializer.deserialize(entity.strokesPayload)
        }
    }

    suspend fun ensureStarterDocumentIfEmpty(): PdfDocumentEntity? = withContext(Dispatchers.IO) {
        if (dao.getDocumentCount() == 0) {
            val guideFile = PdfEngine.generateStarterGuidePdf(context)
            val info = PdfEngine.inspectLocalPdf(context, guideFile, "Master PDF Guide")
            if (info != null) {
                val entity = PdfDocumentEntity(
                    title = info.title,
                    uriString = guideFile.absolutePath,
                    isLocalFile = true,
                    fileSizeBytes = info.fileSizeBytes,
                    pageCount = info.pageCount,
                    sourceType = PdfSourceType.GUIDE.name,
                    thumbnailPath = info.thumbnailPath
                )
                val id = insertDocument(entity)
                return@withContext entity.copy(id = id)
            }
        }
        null
    }

    suspend fun importExternalPdf(uri: Uri): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val localFile = PdfEngine.importExternalPdfToLocal(context, uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to read the selected PDF file."))
            val displayName = PdfEngine.queryDisplayName(context, uri)
            val info = PdfEngine.inspectLocalPdf(context, localFile, displayName)
                ?: run {
                    localFile.delete()
                    return@withContext Result.failure(IllegalStateException("File is not a valid PDF."))
                }
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = localFile.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.IMPORTED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Adds a PDF received from the PC, along with the registry rows that tie it to the PC's file.
     * Fails with [UnreadablePdfException] if Android cannot open it.
     */
    suspend fun importSyncedPdf(
        file: File,
        title: String,
        pcFileId: String,
        sha256: String
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        val stored = PdfEngine.syncedPdfFile(context)
        var thumbnail: String? = null
        var added = false
        try {
            copyToDisk(file, stored)
            val info = PdfEngine.inspectLocalPdf(context, stored, title)
            thumbnail = info?.thumbnailPath
            if (info == null || info.pageCount == 0) throw UnreadablePdfException()
            val entity = PdfDocumentEntity(
                title = title,
                uriString = stored.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.IMPORTED.name,
                thumbnailPath = info.thumbnailPath
            )
            val fingerprint = pdfFingerprint(stored, title, emptyList(), locked = false)
            // A cancellation must not delete the file of a document that is already in the library.
            val id = withContext(NonCancellable) {
                syncDao.insertFromPc(entity, fingerprint, pcFileId, sha256).also {
                    added = true
                    keepForUser(it)
                }
            }
            DriveBackupScheduler.requestSoon(context)
            Result.success(entity.copy(id = id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (!added) {
                stored.delete()
                thumbnail?.let { File(it).delete() }
            }
        }
    }

    /** Removes what a [replaceDocumentFile] that was cut short left behind. Not while one is running. */
    fun deleteStagingFiles() {
        libraryFolder().listFiles { file -> file.name.startsWith(STAGING_PREFIX) && file.name.endsWith(STAGING_SUFFIX) }
            ?.forEach { it.delete() }
    }

    private fun libraryFolder() = File(context.filesDir, "pdfs").apply { mkdirs() }

    private fun copyToDisk(source: File, target: File) {
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
        }
    }

    /**
     * Swaps the stored file of a document for [newFile] in one step, so that a reader that has it open
     * keeps the old one and a crash leaves either. Annotations stay as they are. Fails with
     * [UnreadablePdfException] if Android cannot open the new file and [DocumentLockedException] if the
     * document is locked. A failure changes nothing.
     */
    suspend fun replaceDocumentFile(
        docId: Long,
        newFile: File,
        move: (File, File) -> Boolean = { from, to -> moveIntoPlace(from, to) }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        var newThumbnail: String? = null
        try {
            val info = PdfEngine.inspectLocalPdf(context, newFile)
            newThumbnail = info?.thumbnailPath
            if (info == null || info.pageCount == 0) throw UnreadablePdfException()
            val temp = File.createTempFile(STAGING_PREFIX, STAGING_SUFFIX, libraryFolder())
            val doc: PdfDocumentEntity
            try {
                copyToDisk(newFile, temp)
                // Read only now: the user may have locked or deleted it while the file was being copied.
                doc = dao.getDocumentById(docId) ?: throw IOException("The document is gone")
                if (doc.isLocked) throw DocumentLockedException()
                if (!move(temp, File(doc.uriString))) throw IOException("The document could not be replaced")
            } finally {
                temp.delete()
            }
            // The file is new by now, so a cancellation must not leave the old details with it.
            withContext(NonCancellable) {
                dao.updateFileInfo(docId, info.fileSizeBytes, info.pageCount, info.thumbnailPath)
                newThumbnail = null
            }
            doc.thumbnailPath?.let { File(it).delete() }
            DriveBackupScheduler.requestSoon(context)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            newThumbnail?.let { File(it).delete() }
        }
    }

    suspend fun createTextPdf(
        title: String,
        subtitle: String,
        bodyText: String,
        paperStyle: PaperStyle,
        pageSize: PageSizePreset,
        existingCloudId: String? = null
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "Untitled PDF" }
            val file = PdfEngine.createTextPdf(context, cleanTitle, subtitle.trim(), bodyText, paperStyle, pageSize)
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect created PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.CREATED.name,
                thumbnailPath = info.thumbnailPath,
                cloudProjectId = existingCloudId,
                editableBody = bodyText,
                subtitle = subtitle.trim().takeIf { it.isNotEmpty() }
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Notes that [documentId] is the user's cloud project [projectId], for the backup to Drive. */
    suspend fun linkDriveBackup(uid: String, projectId: String, documentId: Long) = withContext(Dispatchers.IO) {
        driveDao.claim(uid, projectId, documentId)
        DriveBackupScheduler.requestSoon(context)
    }

    /** Has the next backup pass delete a project: [state] says under which condition. */
    suspend fun queueDriveDeletion(uid: String, projectId: String, state: BackupState) = withContext(Dispatchers.IO) {
        driveDao.queueDeletion(uid, projectId, state)
        DriveBackupScheduler.requestSoon(context)
    }

    /** The document of a cloud project, if its real PDF is on the phone. */
    suspend fun localDocumentOf(uid: String, project: CloudPdfProject): Long? = withContext(Dispatchers.IO) {
        val linked = driveDao.find(uid, project.id)?.documentId
        dao.getDocumentsByCloudId(project.id)
            .firstOrNull { File(it.uriString).exists() && !it.isFakeTextPdf(project.sourceType, it.id == linked) }?.id
    }

    /** The documents that carry the id of a project, by what may be done with them. */
    private data class ProjectDocuments(
        val real: List<PdfDocumentEntity>,
        /** Made up by an older version of the app, and then changed by the user, or written by the user. */
        val edited: List<PdfDocumentEntity>,
        /** Made up, and of no use once the real one is here. */
        val untouched: List<PdfDocumentEntity>
    )

    private suspend fun documentsOf(uid: String, project: CloudPdfProject): ProjectDocuments {
        val linked = driveDao.find(uid, project.id)?.documentId
        val (madeUp, real) = dao.getDocumentsByCloudId(project.id)
            .partition { it.isFakeTextPdf(project.sourceType, it.id == linked) }
        val (edited, untouched) = madeUp.partition {
            it.wasEditedSinceMadeUp(project.editableBody, File(it.uriString).lastModified()) ||
                driveDao.keptFor(unlinkedKey(it.id)).isNotEmpty()
        }
        return ProjectDocuments(real, edited, untouched)
    }

    /**
     * Moves a PDF from the user's Drive into the library and returns the id of its document. A document
     * that only lost its file gets it back, and one that was made up by an older version of the app becomes
     * the real one. If the user has changed that, it stays as a document of its own. Throws
     * [UnreadablePdfException] if Android cannot open the file. A failure changes nothing.
     */
    suspend fun addRestoredPdf(file: File, project: CloudPdfProject, uid: String, backup: DriveFile): Long =
        withContext(Dispatchers.IO) {
            val stored = PdfEngine.syncedPdfFile(context)
            var thumbnail: String? = null
            var added = false
            try {
                if (!moveIntoPlace(file, stored)) throw IOException("The file could not be moved")
                val info = PdfEngine.inspectLocalPdf(context, stored, project.title)
                thumbnail = info?.thumbnailPath
                if (info == null || info.pageCount == 0) throw UnreadablePdfException()

                val (real, edited, untouched) = documentsOf(uid, project)
                val old = real.firstOrNull() ?: untouched.firstOrNull()
                val lockHash = old?.lockHash?.takeIf { old.isLocked } ?: backup.lockHash
                val entity = (old ?: PdfDocumentEntity(
                    title = project.title,
                    uriString = "",
                    isLocalFile = true,
                    fileSizeBytes = 0,
                    pageCount = 0,
                    cloudProjectId = project.id,
                    isFavorite = project.favorite,
                    lastReadPage = project.lastReadPage.toInt().coerceAtLeast(0)
                )).copy(
                    uriString = stored.absolutePath,
                    isLocalFile = true,
                    fileSizeBytes = info.fileSizeBytes,
                    pageCount = info.pageCount,
                    thumbnailPath = info.thumbnailPath,
                    isLocked = lockHash != null,
                    lockHash = lockHash
                ).let {
                    // One that only lost its file is still what it was.
                    if (real.isNotEmpty()) it else it.copy(
                        sourceType = project.sourceType,
                        editableBody = project.editableBody,
                        subtitle = project.subtitle,
                        // Of the made-up PDF, if there is one.
                        protectedExportPath = null
                    )
                }
                // A cancellation must not delete the file of a document that is already in the library.
                withContext(NonCancellable) {
                    val unlink = (edited + untouched).filter { it.id != old?.id }.map { it.id }
                    val id = driveDao.saveRestored(uid, project.id, entity, fileFingerprint(stored), backup, unlink)
                    added = true
                    if (old == null) restoreAnnotationsForProject(id, project)
                    listOfNotNull(
                        old?.uriString, old?.thumbnailPath, old?.protectedExportPath.takeIf { real.isEmpty() }
                    ).forEach { File(it).delete() }
                    PcSyncScheduler.requestSoon(context)
                    id
                }
            } finally {
                if (!added) {
                    stored.delete()
                    thumbnail?.let { File(it).delete() }
                }
            }
        }

    /**
     * Makes a document that already holds just what [backup] holds the one of [project], instead of adding a
     * second copy. The PC may have sent it first. Returns its id, or null if there is none that is free.
     */
    suspend fun linkIdentical(project: CloudPdfProject, uid: String, backup: DriveFile): Long? = withContext(Dispatchers.IO) {
        val same = dao.getLocalDocuments().firstOrNull { doc ->
            val file = File(doc.uriString)
            // Cheap first: hardly any file has the same size.
            if (doc.cloudProjectId != null || file.length() != backup.size) return@firstOrNull false
            if (driveDao.keptFor(unlinkedKey(doc.id)).any { it != uid }) return@firstOrNull false
            try {
                val pdf = LocalPdf.read(file) { ensureActive() }
                backup.holds(pdf) && (backup.sha256 == null || backup.sha256 == pdf.sha256)
            } catch (e: DriveLocalFileException) {
                false
            }
        } ?: return@withContext null
        val (real, edited, untouched) = documentsOf(uid, project)
        // It only lost its file, and gets that back by the usual way.
        if (real.isNotEmpty()) return@withContext null
        val lockHash = same.lockHash?.takeIf { same.isLocked } ?: backup.lockHash
        val linked = same.copy(cloudProjectId = project.id, isLocked = lockHash != null, lockHash = lockHash)
        withContext(NonCancellable) {
            val id = driveDao.linkRestored(
                uid, project.id, linked, fileFingerprint(File(same.uriString)), backup, (edited + untouched).map { it.id }
            ) ?: return@withContext null
            untouched.forEach { deleteDocument(it) }
            if (dao.getAnnotationsForDocument(id).isEmpty()) restoreAnnotationsForProject(id, project)
            id
        }
    }

    /**
     * Makes the PDF of a project again from the text it was written with in the app. Null for anything else:
     * text recognised in a scan or an import is not the document.
     */
    suspend fun rebuildFromText(uid: String, project: CloudPdfProject): Result<PdfDocumentEntity>? {
        if (project.sourceType != PdfSourceType.CREATED.name) return null
        val body = project.editableBody?.takeIf(::isOwnText) ?: return null
        return createTextPdf(
            title = project.title,
            subtitle = project.subtitle.orEmpty(),
            bodyText = body,
            paperStyle = project.paperStyleEnum(),
            pageSize = project.pageSizeEnum(),
            existingCloudId = project.id
        ).onSuccess { restored ->
            restoreAnnotationsForProject(restored.id, project)
            linkDriveBackup(uid, project.id, restored.id)
        }
    }

    private suspend fun restoreAnnotationsForProject(documentId: Long, project: CloudPdfProject) {
        project.annotationsSummary?.takeIf { it.isNotBlank() }?.lines()?.forEach { line ->
            val parts = line.split("::", limit = 2)
            if (parts.size == 2) {
                val pageIdx = parts[0].toIntOrNull()
                if (pageIdx != null && parts[1].isNotBlank()) {
                    dao.upsertAnnotation(
                        PdfAnnotationEntity(
                            documentId = documentId,
                            pageIndex = pageIdx,
                            strokesPayload = parts[1]
                        )
                    )
                }
            }
        }
        PcSyncScheduler.requestSoon(context)
    }

    suspend fun createScannedPdf(
        title: String,
        pages: List<ScannedPageItem>,
        pageSize: PageSizePreset
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            if (pages.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Capture or import at least one page."))
            }
            val cleanTitle = title.trim().ifBlank { "Scanned Document" }
            val file = PdfEngine.createScannedPdf(context, cleanTitle, pages, pageSize)
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to build scanned PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.SCANNED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveScanImagesToGallery(
        title: String,
        pages: List<ScannedPageItem>
    ): Int = withContext(Dispatchers.IO) {
        try {
            PdfEngine.exportScannedImagesToGallery(context, title, pages, ::registerSavedImage)
        } catch (e: Exception) {
            0
        }
    }

    suspend fun prepareScanShare(
        title: String,
        pages: List<ScannedPageItem>,
        format: ScanOutputFormat,
        pageSize: PageSizePreset
    ): Result<ScanShare> = withContext(Dispatchers.IO) {
        try {
            when (format) {
                ScanOutputFormat.PDF -> {
                    val file = PdfEngine.createScannedPdfForShare(context, title, pages, pageSize)
                        ?: return@withContext Result.failure(IllegalStateException("No readable pages"))
                    Result.success(ScanShare(listOf(PdfEngine.fileProviderUri(context, file)), "application/pdf"))
                }
                ScanOutputFormat.IMAGES -> {
                    val files = PdfEngine.createScannedImageFilesForShare(context, title, pages)
                    if (files.isEmpty()) {
                        Result.failure(IllegalStateException("No readable pages"))
                    } else {
                        Result.success(
                            ScanShare(files.map { PdfEngine.fileProviderUri(context, it) }, "image/jpeg")
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createImagesPdf(
        title: String,
        imageUris: List<Uri>,
        pageSize: PageSizePreset,
        fitMode: ImageFitMode
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            if (imageUris.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Select at least one photo."))
            }
            val cleanTitle = title.trim().ifBlank { "Photo PDF" }
            val file = PdfEngine.createImagesPdf(context, cleanTitle, imageUris, pageSize, fitMode)
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Could not compile images into PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.IMAGES.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveEditedPagesPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        pageSpecs: List<EditablePageSpec>
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Edited)" }
            val file = PdfEngine.rebuildEditedPagesPdf(context, cleanTitle, sourceDoc, pageSpecs)
                ?: return@withContext Result.failure(IllegalStateException("Could not rebuild edited PDF."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect edited PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun applyWatermarkPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        watermarkText: String,
        colorArgb: Int,
        opacity: Float
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Stamped)" }
            val file = PdfEngine.applyWatermarkPdf(context, cleanTitle, sourceDoc, watermarkText, colorArgb, opacity)
                ?: return@withContext Result.failure(IllegalStateException("Could not apply watermark."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect watermarked PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.WATERMARKED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportPdfToGalleryImages(
        sourceDoc: PdfDocumentEntity,
        startPageOneBased: Int,
        endPageOneBased: Int,
        format: ExportImageFormat
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val count = PdfEngine.exportPdfToGalleryImages(
                context, sourceDoc, startPageOneBased, endPageOneBased, format, ::registerSavedImage
            )
            if (count > 0) Result.success(count)
            else Result.failure(IllegalStateException("Could not export pages as images."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun mergeDocuments(
        title: String,
        documents: List<PdfDocumentEntity>
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            if (documents.size < 2) {
                return@withContext Result.failure(IllegalArgumentException("Choose at least two PDFs to merge."))
            }
            val cleanTitle = title.trim().ifBlank { "Merged PDF" }
            val file = PdfEngine.mergePdfs(context, cleanTitle, documents)
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect merged PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.MERGED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createNUpLayout(
        title: String,
        sourceDoc: PdfDocumentEntity,
        pagesPerSheet: Int
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (${pagesPerSheet}-up)" }
            val file = PdfEngine.createNUpPdf(context, cleanTitle, sourceDoc, pagesPerSheet)
                ?: return@withContext Result.failure(IllegalStateException("Unable to build the multi-page layout."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect the generated PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.N_UP.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun extractPageRange(
        title: String,
        sourceDoc: PdfDocumentEntity,
        startPageOneBased: Int,
        endPageOneBased: Int
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (pp. $startPageOneBased-$endPageOneBased)" }
            val file = PdfEngine.extractPageRange(context, cleanTitle, sourceDoc, startPageOneBased, endPageOneBased)
                ?: return@withContext Result.failure(IllegalStateException("Unable to extract pages from PDF."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect extracted PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EXTRACTED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportAnnotatedCopy(documentId: Long): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val sourceDoc = dao.getDocumentById(documentId)
                ?: return@withContext Result.failure(IllegalStateException("Document not found."))
            val strokesMap = getAllStrokesMap(documentId)
            val file = PdfEngine.exportAnnotatedPdf(context, sourceDoc, strokesMap)
                ?: return@withContext Result.failure(IllegalStateException("Unable to export annotated PDF."))
            val cleanTitle = "${sourceDoc.title} (Annotated)"
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect exported PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** What may leave the app. Null for a locked document without a protected copy, as one restored from Drive. */
    private fun shareable(doc: PdfDocumentEntity): PdfDocumentEntity? {
        if (!doc.isLocked) return doc
        val copy = doc.protectedExportPath?.takeIf { it.isNotBlank() && File(it).exists() } ?: return null
        return doc.copy(uriString = copy, isLocalFile = true)
    }

    /**
     * Makes the protected copy of a locked document that has none, now that the user has typed the password.
     * Does nothing for a wrong one.
     */
    suspend fun ensureProtectedCopy(documentId: Long, password: String) = withContext(Dispatchers.IO) {
        val doc = dao.getDocumentById(documentId) ?: return@withContext
        if (!doc.isLocked || shareable(doc) != null || !verifyDocumentPassword(doc, password)) return@withContext
        val copy = PdfSecurityAndToolsEngine.createPasswordProtectedExportPdf(context, doc, password) ?: return@withContext
        dao.updateDocumentLock(doc.id, isLocked = true, doc.lockHash, copy.absolutePath)
        PcSyncScheduler.requestSoon(context)
    }

    suspend fun saveDocumentToUri(doc: PdfDocumentEntity, destUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val exportDoc = shareable(doc) ?: return@withContext false
        PdfEngine.exportDocumentToUri(context, exportDoc, destUri)
    }

    suspend fun getShareUri(doc: PdfDocumentEntity): Uri? = withContext(Dispatchers.IO) {
        val shareDoc = shareable(doc) ?: return@withContext null
        PdfEngine.getShareableUri(context, shareDoc)
    }

    suspend fun applySignatureAndStampsPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        request: SignatureStampRequest
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Signed)" }
            val file = PdfSecurityAndToolsEngine.applySignatureAndStampsPdf(context, cleanTitle, sourceDoc, request)
                ?: return@withContext Result.failure(IllegalStateException("Unable to apply signature to PDF."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect signed PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath,
                folderId = sourceDoc.folderId,
                tags = sourceDoc.tags
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun compressPdf(
        title: String,
        sourceDoc: PdfDocumentEntity,
        level: CompressionLevel
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Compressed)" }
            val file = PdfSecurityAndToolsEngine.compressPdf(context, cleanTitle, sourceDoc, level)
                ?: return@withContext Result.failure(IllegalStateException("Unable to compress PDF."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect compressed PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath,
                folderId = sourceDoc.folderId,
                tags = sourceDoc.tags
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** True if [sourceDoc] has at least one fillable AcroForm field. */
    suspend fun hasFillableForm(sourceDoc: PdfDocumentEntity): Boolean = withContext(Dispatchers.IO) {
        PdfFormEngine.hasFillableForm(context, sourceDoc)
    }

    /** Lists [sourceDoc]'s fillable AcroForm fields with their current values. */
    suspend fun listFormFields(sourceDoc: PdfDocumentEntity): List<PdfFormField> = withContext(Dispatchers.IO) {
        PdfFormEngine.listFormFields(context, sourceDoc)
    }

    /** Compares [docA] and [docB]'s text line by line and returns the diff result. */
    suspend fun compareDocuments(docA: PdfDocumentEntity, docB: PdfDocumentEntity): Result<List<PdfDiffLine>> =
        withContext(Dispatchers.IO) {
            PdfCompareEngine.compareDocuments(context, docA, docB)
        }

    suspend fun fillPdfForm(
        title: String,
        sourceDoc: PdfDocumentEntity,
        values: Map<String, String>
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Filled)" }
            val file = PdfFormEngine.fillFormFields(context, cleanTitle, sourceDoc, values)
                ?: return@withContext Result.failure(IllegalStateException("Could not fill out this PDF form."))
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect filled PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath,
                folderId = sourceDoc.folderId,
                tags = sourceDoc.tags
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Applies a standard PKCS#7 digital signature to [sourceDoc] using a locally generated
     * self-signed identity (see [PdfDigitalSignatureEngine] for the full caveats on that).
     */
    suspend fun signPdfDigitally(
        title: String,
        sourceDoc: PdfDocumentEntity,
        signerName: String,
        reason: String
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val cleanTitle = title.trim().ifBlank { "${sourceDoc.title} (Signed)" }
            val file = PdfDigitalSignatureEngine.signPdf(context, cleanTitle, sourceDoc, signerName.trim(), reason.trim())
                .getOrElse { return@withContext Result.failure(it) }
            val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                ?: return@withContext Result.failure(IllegalStateException("Failed to inspect signed PDF."))
            val entity = PdfDocumentEntity(
                title = info.title,
                uriString = file.absolutePath,
                isLocalFile = true,
                fileSizeBytes = info.fileSizeBytes,
                pageCount = info.pageCount,
                sourceType = PdfSourceType.EDITED.name,
                thumbnailPath = info.thumbnailPath,
                folderId = sourceDoc.folderId,
                tags = sourceDoc.tags
            )
            val id = insertDocument(entity)
            Result.success(entity.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Extracts [sourceDoc]'s text into a minimal .docx file and returns a share-ready Uri for it. */
    suspend fun exportToWord(sourceDoc: PdfDocumentEntity): Result<Uri> = withContext(Dispatchers.IO) {
        PdfWordExportEngine.exportToDocx(context, sourceDoc, sourceDoc.title).mapCatching { file ->
            val authority = "${context.packageName}.fileprovider"
            FileProvider.getUriForFile(context, authority, file)
        }
    }

    suspend fun importWordDocument(sourceUri: Uri, title: String): Result<PdfDocumentEntity> =
        withContext(Dispatchers.IO) {
            try {
                val cleanTitle = title.trim().ifBlank { "Imported Document" }
                val file = PdfWordExportEngine.importDocxToPdf(context, sourceUri, cleanTitle)
                    .getOrElse { return@withContext Result.failure(it) }
                val info = PdfEngine.inspectLocalPdf(context, file, cleanTitle)
                    ?: return@withContext Result.failure(IllegalStateException("Failed to inspect the converted PDF."))
                val entity = PdfDocumentEntity(
                    title = info.title,
                    uriString = file.absolutePath,
                    isLocalFile = true,
                    fileSizeBytes = info.fileSizeBytes,
                    pageCount = info.pageCount,
                    sourceType = PdfSourceType.CREATED.name,
                    thumbnailPath = info.thumbnailPath
                )
                val id = insertDocument(entity)
                Result.success(entity.copy(id = id))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun lockDocumentWithPassword(
        sourceDoc: PdfDocumentEntity,
        password: String
    ): Result<PdfDocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val encryptedFile = PdfSecurityAndToolsEngine.createPasswordProtectedExportPdf(context, sourceDoc, password)
                ?: return@withContext Result.failure(IllegalStateException("Unable to encrypt PDF with password."))
            val hash = PdfSecurityAndToolsEngine.hashPassword(password)
            sourceDoc.protectedExportPath?.let { old -> runCatching { File(old).delete() } }
            dao.updateDocumentLock(
                id = sourceDoc.id,
                isLocked = true,
                lockHash = hash,
                protectedExportPath = encryptedFile.absolutePath
            )
            PcSyncScheduler.requestSoon(context)
            DriveBackupScheduler.requestSoon(context)
            Result.success(
                sourceDoc.copy(
                    isLocked = true,
                    lockHash = hash,
                    protectedExportPath = encryptedFile.absolutePath
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun removeDocumentLock(doc: PdfDocumentEntity) = withContext(Dispatchers.IO) {
        doc.protectedExportPath?.let { path -> runCatching { File(path).delete() } }
        dao.updateDocumentLock(id = doc.id, isLocked = false, lockHash = null, protectedExportPath = null)
        PcSyncScheduler.requestSoon(context)
        DriveBackupScheduler.requestSoon(context)
    }

    fun verifyDocumentPassword(doc: PdfDocumentEntity, password: String): Boolean =
        PdfSecurityAndToolsEngine.verifyPassword(password, doc.lockHash)

    // Folders & Tags
    suspend fun createFolder(name: String, colorArgb: Int, parentFolderId: Long? = null): Long = withContext(Dispatchers.IO) {
        dao.insertFolder(PdfFolderEntity(name = name.trim(), colorArgb = colorArgb, parentFolderId = parentFolderId))
    }

    suspend fun deleteFolder(folderId: Long) = withContext(Dispatchers.IO) {
        dao.clearFolderFromDocuments(folderId)
        dao.promoteChildFolders(folderId)
        dao.deleteFolderById(folderId)
    }

    suspend fun updateDocumentFolderAndTags(docId: Long, folderId: Long?, tags: String) = withContext(Dispatchers.IO) {
        dao.updateDocumentFolder(docId, folderId)
        val normalizedTags = tags.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
        dao.updateDocumentTags(docId, normalizedTags)
    }

    // Saved Signatures
    suspend fun saveSignature(name: String, strokes: List<InkStroke>): Long = withContext(Dispatchers.IO) {
        dao.insertSignature(
            SavedSignatureEntity(
                name = name.trim().ifBlank { "Signature" },
                strokesPayload = StrokeSerializer.serialize(strokes)
            )
        )
    }

    suspend fun deleteSignature(signatureId: Long) = withContext(Dispatchers.IO) {
        dao.deleteSignatureById(signatureId)
    }

    suspend fun updateReadingProgress(documentId: Long, pageIndex: Int) = withContext(Dispatchers.IO) {
        dao.updateReadingProgress(documentId, pageIndex)
    }

    suspend fun toggleFavorite(doc: PdfDocumentEntity) = withContext(Dispatchers.IO) {
        dao.updateFavorite(doc.id, !doc.isFavorite)
    }

    suspend fun renameDocument(documentId: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) {
            dao.updateTitle(documentId, trimmed)
            PcSyncScheduler.requestSoon(context)
        }
    }

    /** Stores OCR'd (or any other extracted) text so the document becomes searchable by content. */
    suspend fun updateEditableBody(documentId: Long, text: String) = withContext(Dispatchers.IO) {
        dao.updateEditableBody(documentId, text)
    }

    /**
     * Runs on-device OCR over [doc]'s pages and, if any text was found, saves it so the
     * document becomes searchable by content. Returns the recognized character count, or
     * null if OCR failed or found nothing.
     */
    suspend fun ocrDocument(doc: PdfDocumentEntity): Int? {
        val text = ocrExtractText(context, doc)?.takeIf { it.isNotBlank() } ?: return null
        updateEditableBody(doc.id, text)
        return text.length
    }

    /** Same as [ocrDocument] but uses the Arabic-script Tesseract engine instead of ML Kit. */
    suspend fun ocrDocumentArabic(doc: PdfDocumentEntity): Int? {
        val text = PdfArabicOcrEngine.ocrExtractArabicText(context, doc)?.takeIf { it.isNotBlank() } ?: return null
        updateEditableBody(doc.id, text)
        return text.length
    }

    suspend fun deleteDocument(doc: PdfDocumentEntity) = withContext(Dispatchers.IO) {
        dao.deleteDocumentById(doc.id)
        driveDao.forgetKept(unlinkedKey(doc.id))
        if (doc.isLocalFile) runCatching { File(doc.uriString).delete() }
        doc.thumbnailPath?.let { path -> runCatching { File(path).delete() } }
        doc.protectedExportPath?.let { path -> runCatching { File(path).delete() } }
    }

    suspend fun saveOrUpdateBookmark(documentId: Long, pageIndex: Int, label: String, note: String) =
        withContext(Dispatchers.IO) {
            val existing = dao.getBookmarkForPage(documentId, pageIndex)
            val entry = PdfBookmarkEntity(
                id = existing?.id ?: 0,
                documentId = documentId,
                pageIndex = pageIndex,
                label = label.trim().ifBlank { "Page ${pageIndex + 1}" },
                note = note.trim()
            )
            dao.insertBookmark(entry)
        }

    suspend fun deleteBookmark(bookmarkId: Long): PdfBookmarkEntity? = withContext(Dispatchers.IO) {
        val existing = dao.getBookmarkById(bookmarkId)
        dao.deleteBookmarkById(bookmarkId)
        existing
    }

    suspend fun savePageStrokes(documentId: Long, pageIndex: Int, strokes: List<InkStroke>) =
        withContext(Dispatchers.IO) {
            if (strokes.isEmpty()) {
                dao.deleteAnnotationForPage(documentId, pageIndex)
            } else {
                dao.upsertAnnotation(
                    PdfAnnotationEntity(
                        documentId = documentId,
                        pageIndex = pageIndex,
                        strokesPayload = StrokeSerializer.serialize(strokes)
                    )
                )
            }
            PcSyncScheduler.requestSoon(context)
        }

    private companion object {
        const val STAGING_PREFIX = ".pc-sync-"
        const val STAGING_SUFFIX = ".part"
    }
}

package com.example.cloud

import com.example.data.AppPreferencesRepository
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.PdfSourceType
import com.example.drive.DriveBackupDao
import com.example.drive.isProjectId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Which cloud project a document on this phone belongs to, and what goes with it when it is deleted. */
class CloudDocuments(
    private val repository: PdfRepository,
    private val dao: PdfDao,
    private val driveDao: DriveBackupDao,
    private val prefs: AppPreferencesRepository,
    private val store: CloudProjectStore
) {
    /** What the project was made as. Null if the user has no such project. */
    suspend fun sourceTypeOf(uid: String, projectId: String): String? = store.sourceTypeOf(uid, projectId)

    /**
     * Brings the cloud project of [doc] up to date, making one if it has none, and returns its id. Throws an
     * IOException if the cloud cannot be reached and [CloudRefusedException] if it does not take the document.
     */
    suspend fun sync(
        uid: String,
        doc: PdfDocumentEntity,
        paperStyle: PaperStyle? = null,
        pageSize: PageSizePreset? = null,
        watermarkText: String? = null
    ): String = linking.withLock {
        // Read again: someone else may have linked it meanwhile.
        val linked = dao.getDocumentById(doc.id)?.cloudProjectId ?: doc.cloudProjectId
        val id = linked?.takeIf(::isProjectId) ?: newId(uid, doc)
        store.save(uid, id, doc, paperStyle, pageSize, watermarkText)
        withContext(NonCancellable) {
            if (linked != id) repository.linkCloudProjectId(doc.id, id)
            repository.linkDriveBackup(uid, id, doc.id)
        }
        newIds.remove(key(uid, doc))
        id
    }

    /**
     * Gives [doc] a cloud project of its own, because its present one stands for another PDF, and returns the
     * new id. That project and its backup are not touched. Throws like [sync].
     */
    suspend fun giveOwnProject(uid: String, doc: PdfDocumentEntity): String = linking.withLock {
        val old = doc.cloudProjectId!!
        val now = dao.getDocumentById(doc.id)?.cloudProjectId
        if (now != null && now != old) return@withLock now
        val id = newId(uid, doc)
        store.save(uid, id, doc)
        val strokes = repository.getAllStrokesMap(doc.id)
        if (strokes.isNotEmpty()) store.saveAnnotations(uid, id, strokes)
        withContext(NonCancellable) { driveDao.moveToOwnProject(uid, doc.id, old, id) }
        newIds.remove(key(uid, doc))
        id
    }

    /**
     * Deletes a document and, for a signed-in user, its project and backup, unless another document on this
     * phone belongs to the same project.
     */
    suspend fun deleteDocument(uid: String?, doc: PdfDocumentEntity) {
        val projectId = doc.cloudProjectId
        if (uid == null || projectId == null || isForeign(uid, projectId) || mayBeFake(uid, projectId, doc)) {
            repository.deleteDocument(doc)
            return
        }
        val other = dao.getDocumentsByCloudId(projectId).firstOrNull { it.id != doc.id }
        withContext(NonCancellable) {
            // First, so that a crash cannot leave the Drive file behind.
            if (other == null) queueDeletion(uid, projectId, onThisPhone = true)
            repository.deleteDocument(doc)
            if (other != null) repository.linkDriveBackup(uid, projectId, other.id)
        }
        if (other == null) store.delete(uid, projectId)
    }

    /** Whether the project is known to be another user's of this phone. */
    private suspend fun isForeign(uid: String, projectId: String) =
        driveDao.find(uid, projectId) == null && projectId in driveDao.knownProjects()

    /** Deletes a cloud project, its backup and every document of it on this phone. */
    suspend fun deleteProject(uid: String, projectId: String) {
        withContext(NonCancellable) {
            val documents = dao.getDocumentsByCloudId(projectId)
            val here = documents.any { !mayBeFake(uid, projectId, it) }
            queueDeletion(uid, projectId, onThisPhone = here)
            documents.forEach { repository.deleteDocument(it) }
        }
        // Last: offline this waits for the connection.
        store.delete(uid, projectId)
    }

    /**
     * Deleting a made-up PDF must not delete the real one. When that cannot be told, the project is kept:
     * the user can still delete it in the settings.
     */
    private suspend fun mayBeFake(uid: String, projectId: String, doc: PdfDocumentEntity): Boolean {
        if (driveDao.find(uid, projectId)?.documentId == doc.id) return false
        if (doc.isFakeTextPdf(null, linked = false)) return true
        val type = try {
            store.sourceTypeOf(uid, projectId)
        } catch (e: IOException) {
            return doc.sourceType == PdfSourceType.CREATED.name
        }
        return doc.isFakeTextPdf(type, linked = false)
    }

    /**
     * A document that has always been on this phone can only be in Drive if the backup was ever switched on
     * here. Otherwise there is nothing to delete, and nothing to remember.
     */
    private suspend fun queueDeletion(uid: String, projectId: String, onThisPhone: Boolean) {
        val seen = driveDao.find(uid, projectId)?.driveFileId != null
        val used = prefs.driveBackupFlow(uid).first().enabled != null
        if (seen || used || !onThisPhone) repository.queueDriveDeletion(uid, projectId) else driveDao.forget(uid, projectId)
    }

    // The same id for every try, or an answer that got lost would leave a project behind.
    private fun newId(uid: String, doc: PdfDocumentEntity) =
        newIds.getOrPut(key(uid, doc)) { "proj_${UUID.randomUUID().toString().replace("-", "")}" }

    private fun key(uid: String, doc: PdfDocumentEntity) = "$uid/${doc.id}/${doc.createdAt}"

    private companion object {
        // One at a time in the whole process, so that no document gets two projects.
        val linking = Mutex()
        val newIds = ConcurrentHashMap<String, String>()
    }
}

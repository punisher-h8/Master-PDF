package com.example.cloud

import android.util.Log
import com.example.data.AppPreferencesRepository
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.PdfSourceType
import com.example.drive.BackupState
import com.example.drive.DriveBackupDao
import com.example.drive.isProjectId
import com.example.drive.unlinkedKey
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
    /**
     * What the project was made as. Null if the user has no such project. Like everything here that asks the
     * cloud, throws a [CloudUnreachableException] or a [CloudRefusedException].
     */
    suspend fun sourceTypeOf(uid: String, projectId: String): String? = asked { store.sourceTypeOf(uid, projectId) }

    /** Deletes only the project itself, once its backup is gone. */
    suspend fun deleteProjectEntry(uid: String, projectId: String) = asked { store.delete(uid, projectId) }

    /**
     * Brings the cloud project of [doc] up to date, making one if it has none, and returns its id. Null if
     * the document was deleted meanwhile, or belongs to another user of this phone.
     */
    suspend fun sync(
        uid: String,
        doc: PdfDocumentEntity,
        paperStyle: PaperStyle? = null,
        pageSize: PageSizePreset? = null,
        watermarkText: String? = null
    ): String? = linking.withLock {
        // Read again: someone else may have linked it meanwhile.
        val old = (dao.getDocumentById(doc.id) ?: return@withLock null).cloudProjectId
        if (driveDao.keptFor(unlinkedKey(doc.id)).any { it != uid }) return@withLock null
        val id = old?.takeIf(::isProjectId) ?: newId(uid, doc)
        // Before the cloud is asked: whatever happens then, nobody else may link it.
        if (driveDao.find(uid, id)?.documentId != doc.id) driveDao.keepFor(uid, doc.id)
        saveOrCleanUp(uid, id, doc, isNew = old != id) { store.save(uid, id, doc, paperStyle, pageSize, watermarkText) }
        withContext(NonCancellable) {
            if (driveDao.linkIfStill(doc.id, old, id) > 0) {
                repository.linkDriveBackup(uid, id, doc.id)
                newIds.remove(key(uid, doc))
                id
            } else {
                // Deleted, or restored as another project, while the cloud was busy.
                if (old != id) dropNewProject(uid, id, doc)
                dao.getDocumentById(doc.id)?.cloudProjectId
            }
        }
    }

    /**
     * Gives [doc] a cloud project of its own, because its present one stands for another PDF, and returns the
     * new id, or null if the document was deleted meanwhile. That project and its backup are not touched.
     */
    suspend fun giveOwnProject(uid: String, doc: PdfDocumentEntity): String? = linking.withLock {
        val old = doc.cloudProjectId!!
        val now = (dao.getDocumentById(doc.id) ?: return@withLock null).cloudProjectId
        if (now != null && now != old) return@withLock now
        val id = newId(uid, doc)
        saveOrCleanUp(uid, id, doc, isNew = true) {
            store.save(uid, id, doc)
            val strokes = repository.getAllStrokesMap(doc.id)
            if (strokes.isNotEmpty()) store.saveAnnotations(uid, id, strokes)
        }
        withContext(NonCancellable) {
            if (dao.getDocumentById(doc.id) == null) {
                dropNewProject(uid, id, doc)
                null
            } else {
                driveDao.moveToOwnProject(uid, doc.id, old, id)
                newIds.remove(key(uid, doc))
                id
            }
        }
    }

    /** A save that got no answer may still have made the project. */
    private suspend fun saveOrCleanUp(uid: String, id: String, doc: PdfDocumentEntity, isNew: Boolean, save: suspend () -> Unit) {
        try {
            asked { save() }
        } catch (e: IOException) {
            if (isNew && dao.getDocumentById(doc.id) == null) dropNewProject(uid, id, doc)
            throw e
        }
    }

    /** A project whose document is gone would stand for nothing. */
    private suspend fun dropNewProject(uid: String, id: String, doc: PdfDocumentEntity) {
        newIds.remove(key(uid, doc))
        deleteQuietly(uid, id)
    }

    /**
     * Deletes a document and, for a signed-in user, its project and backup, unless another document on this
     * phone belongs to the same project, or Drive holds a version that this phone does not have. Then that
     * version stays, and can be restored.
     */
    suspend fun deleteDocument(uid: String?, doc: PdfDocumentEntity) {
        val projectId = doc.cloudProjectId
        if (uid == null || projectId == null || isForeign(uid, projectId) || mayBeFake(uid, projectId, doc)) {
            repository.deleteDocument(doc)
            return
        }
        val other = dao.getDocumentsByCloudId(projectId).firstOrNull { it.id != doc.id }
        val differs = driveDao.find(uid, projectId)?.state == BackupState.CONFLICT
        var inDrive = true
        withContext(NonCancellable) {
            // First, so that a crash cannot leave the Drive file behind.
            when {
                other != null -> Unit
                differs -> driveDao.forget(uid, projectId)
                else -> inDrive = queueDeletion(uid, projectId, BackupState.DELETE_DOCUMENT, onThisPhone = true)
            }
            repository.deleteDocument(doc)
            if (other != null) repository.linkDriveBackup(uid, projectId, other.id)
        }
        // Otherwise the project goes once Drive was compared.
        if (!inDrive) deleteQuietly(uid, projectId)
    }

    /** Deletes a cloud project, whatever Drive holds of it, and every document of it on this phone. */
    suspend fun deleteProject(uid: String, projectId: String) {
        withContext(NonCancellable) {
            val documents = dao.getDocumentsByCloudId(projectId)
            val here = documents.any { !mayBeFake(uid, projectId, it) }
            queueDeletion(uid, projectId, BackupState.DELETE, onThisPhone = here)
            documents.forEach { repository.deleteDocument(it) }
        }
        // Last: offline this takes a while.
        deleteQuietly(uid, projectId)
    }

    /** Offline, Firestore carries it out later by itself. */
    private suspend fun deleteQuietly(uid: String, projectId: String) {
        try {
            deleteProjectEntry(uid, projectId)
        } catch (e: CloudRefusedException) {
            Log.w(TAG, "Project not deleted: refused")
        } catch (e: CloudUnreachableException) {
            Log.w(TAG, "Project not deleted yet")
        }
    }

    private inline fun <T> asked(question: () -> T): T = try {
        question()
    } catch (e: IOException) {
        throw CloudUnreachableException()
    }

    /** Whether the project is known to be another user's of this phone. */
    private suspend fun isForeign(uid: String, projectId: String) =
        driveDao.find(uid, projectId) == null && projectId in driveDao.knownProjects()

    /**
     * Deleting a made-up PDF must not delete the real one. When that cannot be told, the project is kept:
     * the user can still delete it in the settings.
     */
    private suspend fun mayBeFake(uid: String, projectId: String, doc: PdfDocumentEntity): Boolean {
        if (driveDao.find(uid, projectId)?.documentId == doc.id) return false
        if (doc.isFakeTextPdf(null, linked = false)) return true
        val unknown = doc.sourceType == PdfSourceType.CREATED.name
        val type = try {
            sourceTypeOf(uid, projectId)
        } catch (e: CloudUnreachableException) {
            // Only the type matters here, and that never changes.
            store.rememberedSourceTypeOf(uid, projectId) ?: return unknown
        } catch (e: CloudRefusedException) {
            return unknown
        }
        return doc.isFakeTextPdf(type, linked = false)
    }

    /**
     * A document that has always been on this phone can only be in Drive if the backup was ever switched on
     * here. Otherwise there is nothing to delete, and nothing to remember. Returns whether there may be.
     */
    private suspend fun queueDeletion(uid: String, projectId: String, state: BackupState, onThisPhone: Boolean): Boolean {
        val seen = driveDao.find(uid, projectId)?.driveFileId != null
        val used = prefs.driveBackupFlow(uid).first().enabled != null
        val possible = seen || used || !onThisPhone
        if (possible) repository.queueDriveDeletion(uid, projectId, state) else driveDao.forget(uid, projectId)
        return possible
    }

    // The same id for every try, or an answer that got lost would leave a project behind.
    private fun newId(uid: String, doc: PdfDocumentEntity) =
        newIds.getOrPut(key(uid, doc)) { "proj_${UUID.randomUUID().toString().replace("-", "")}" }

    private fun key(uid: String, doc: PdfDocumentEntity) = "$uid/${doc.id}/${doc.createdAt}"

    private companion object {
        const val TAG = "CloudDocuments"

        // One at a time in the whole process, so that no document gets two projects.
        val linking = Mutex()
        val newIds = ConcurrentHashMap<String, String>()
    }
}

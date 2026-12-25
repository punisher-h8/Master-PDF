package com.example.drive

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudRefusedException
import com.example.cloud.CloudSyncRepository
import com.example.cloud.FirestoreProjectStore
import com.example.cloud.isFakeTextPdf
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.sync.RetryBackoff
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Why documents are not all backed up. Stored by name. */
enum class DriveProblem {
    NEEDS_PERMISSION,

    /** The user's Google account is not on this phone. */
    ACCOUNT_MISSING,
    DRIVE_FULL,

    /** Drive could not be reached or is overloaded. That is tried again by itself. */
    OFFLINE,
    FAILED
}

/** [RETRY] if waiting may help. */
enum class PassResult { DONE, RETRY }

/** What to tell the user about an error of Drive or the network. */
fun Throwable.driveProblem() = when {
    this is DrivePermissionException -> DriveProblem.NEEDS_PERMISSION
    this is DriveAccountMissingException -> DriveProblem.ACCOUNT_MISSING
    this is DriveFullException -> DriveProblem.DRIVE_FULL
    isTransient() -> DriveProblem.OFFLINE
    else -> DriveProblem.FAILED
}

/** Brings the signed-in user's Drive up to date with the library. */
class DriveBackupEngine internal constructor(
    private val dao: PdfDao,
    private val driveDao: DriveBackupDao,
    private val prefs: AppPreferencesRepository,
    private val clientFor: (DriveAccount) -> DriveApi,
    private val currentAccount: () -> DriveAccount?,
    private val cloud: CloudDocuments,
    private val backoff: RetryBackoff = sharedBackoff
) {
    /** Whether a pass is in progress, started by anyone. */
    val running: StateFlow<Boolean> get() = passRunning

    /** Has the next pass try again what could not be uploaded. */
    fun forgetFailures() = backoff.clear()

    /** One pass. What fails is left for the next one. */
    suspend fun runOnce(): PassResult = withContext(Dispatchers.IO) {
        passes.withLock {
            val account = currentAccount() ?: return@withLock PassResult.DONE
            val enabled = isEnabled(account)
            if (!enabled && driveDao.deletionCount(account.uid) == 0) return@withLock PassResult.DONE
            passRunning.value = true
            try {
                val problem = try {
                    reconcile(account, enabled)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PassEndedException) {
                    return@withLock PassResult.DONE
                } catch (e: DriveSignedOutException) {
                    return@withLock PassResult.DONE
                } catch (e: IOException) {
                    ensureActive()
                    // Google would have to ask first, so nobody ever let the app into this Drive.
                    if (e is DrivePermissionException && e.consent != null && !wasEverSwitched(account)) {
                        driveDao.forgetUnseenDeletions(account.uid)
                    }
                    Log.w(TAG, "Pass ended: ${e.javaClass.simpleName}")
                    e.driveProblem()
                }
                if (isEnabled(account)) {
                    prefs.setDriveProblem(account.uid, problem)
                    if (problem == null) prefs.setDriveLastBackup(account.uid, System.currentTimeMillis())
                }
                if (problem == DriveProblem.OFFLINE) PassResult.RETRY else PassResult.DONE
            } finally {
                passRunning.value = false
            }
        }
    }

    private suspend fun isEnabled(account: DriveAccount) = prefs.driveBackupFlow(account.uid).first().enabled == true

    private suspend fun wasEverSwitched(account: DriveAccount) =
        prefs.driveBackupFlow(account.uid).first().enabled != null

    /** The user signed out or switched the backup off during the pass. */
    private class PassEndedException : Exception()

    private suspend fun checkGoOn(account: DriveAccount, enabled: Boolean) {
        if (currentAccount()?.uid != account.uid || (enabled && !isEnabled(account))) throw PassEndedException()
    }

    /** What kept documents from being linked. [held] are projects whose backup must not be changed for now. */
    private class Linking(var offline: Boolean = false, var refused: Boolean = false, val held: MutableSet<String> = mutableSetOf()) {
        /** Returns whether [action] worked. */
        inline fun attempt(action: () -> Unit): Boolean = try {
            action()
            true
        } catch (e: IOException) {
            offline = true
            false
        } catch (e: CloudRefusedException) {
            refused = true
            false
        }
    }

    /**
     * Gives every document of the user a cloud project that stands for it alone, and a row that says so.
     * Documents linked by older versions have no row yet, and may share a project or be a made-up PDF.
     */
    private suspend fun linkDocuments(account: DriveAccount): Linking {
        val uid = account.uid
        val result = Linking()
        val (linked, unlinked) = dao.getLocalDocuments().filter { File(it.uriString).length() > 0 }
            .partition { isProjectId(it.cloudProjectId) }
        for (doc in unlinked) {
            checkGoOn(account, true)
            result.attempt { cloud.sync(uid, doc) }
        }

        val known = driveDao.knownProjects().toSet()
        for ((projectId, documents) in linked.groupBy { it.cloudProjectId!! }) {
            checkGoOn(account, true)
            val row = driveDao.find(uid, projectId)
            // Another user's, or about to be deleted.
            if (row == null && projectId in known || row?.state == BackupState.DELETE) continue
            // The usual case, for which the cloud is not asked.
            if (row != null && documents.all { it.id == row.documentId }) continue
            val settled = result.attempt {
                val type = cloud.sourceTypeOf(uid, projectId)
                if (type == null && row == null) return@attempt // Not this user's.
                val real = documents.filter { !it.isFakeTextPdf(type, linked = it.id == row?.documentId) }
                val owner = when {
                    // Even if its file is missing for now.
                    row != null && dao.getDocumentById(row.documentId) != null -> row.documentId
                    else -> real.maxByOrNull { it.id }?.id?.also { driveDao.claim(uid, projectId, it) }
                }
                for (doc in real) if (doc.id != owner) cloud.giveOwnProject(uid, doc)
            }
            // The other document's only backup may be the one that would be replaced.
            if (!settled) result.held += projectId
        }
        return result
    }

    /** Returns what kept documents from being backed up, or throws it if it concerns all of them. */
    private suspend fun reconcile(account: DriveAccount, enabled: Boolean): DriveProblem? {
        val linking = if (enabled) linkDocuments(account) else Linking()
        val client = clientFor(account)
        val inDrive = client.list().groupBy { it.name }
        var failed = linking.refused

        for (row in driveDao.all(account.uid).filter { it.state == BackupState.DELETE }) {
            checkGoOn(account, enabled)
            // Read again: it may have been linked again meanwhile.
            if (driveDao.find(account.uid, row.projectId)?.state != BackupState.DELETE) continue
            val listed = inDrive[driveFileName(row.projectId)].orEmpty().map { it.id }
            val deleted = attempt {
                for (id in (listed + listOfNotNull(row.driveFileId)).distinct()) client.delete(id)
                driveDao.deletionDone(account.uid, row.projectId)
            }
            if (!deleted) failed = true
        }
        if (!enabled) return null

        for (projectId in plan(account, client, inDrive)) {
            if (projectId in linking.held) continue
            checkGoOn(account, enabled)
            var done = true
            if (!attempt { done = backUp(account, projectId, client) } || !done) failed = true
        }
        return when {
            failed -> DriveProblem.FAILED
            linking.offline -> DriveProblem.OFFLINE
            else -> null
        }
    }

    /** Returns false if only this one file failed. Throws what concerns all of them. */
    private inline fun attempt(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (e: DriveException) {
        if (e is DriveSignedOutException || e.driveProblem() != DriveProblem.FAILED) throw e
        Log.w(TAG, "One file failed: ${e.javaClass.simpleName}")
        false
    } catch (e: CloudRefusedException) {
        false
    }

    /**
     * Compares every row with its file and with Drive, and returns the projects to upload, the smallest
     * first. A row is only DONE while Drive holds the very version that was confirmed.
     */
    private suspend fun plan(account: DriveAccount, client: DriveApi, inDrive: Map<String, List<DriveFile>>): List<String> {
        val uid = account.uid
        val sizes = mutableMapOf<String, Long>()
        for (row in driveDao.all(uid).filter { it.state != BackupState.DELETE }) {
            val doc = dao.getDocumentById(row.documentId)?.takeIf { it.cloudProjectId == row.projectId } ?: continue
            val file = File(doc.uriString).takeIf { it.length() > 0 } ?: continue
            val newest = inDrive[driveFileName(row.projectId)].newest()
            if (newest == null && row.driveFileId != null) {
                if (row.state == BackupState.GONE) continue
                if (cloud.sourceTypeOf(uid, row.projectId) == null) {
                    // Deleted on another phone: a new backup would belong to nothing.
                    driveDao.setState(uid, row.projectId, BackupState.GONE)
                    continue
                }
            }
            val unchanged = row.confirmedMd5 != null && row.fingerprint == fileFingerprint(file)
            when {
                unchanged && newest != null && newest.md5 == row.confirmedMd5 -> {
                    driveDao.setState(uid, row.projectId, BackupState.DONE)
                    if (doc.lock() != row.lockHash) attempt {
                        client.setLock(newest.id, doc.lock())
                        driveDao.setLock(uid, row.projectId, doc.lock())
                    }
                }
                unchanged && newest != null -> driveDao.setState(uid, row.projectId, BackupState.CONFLICT)
                file.length() > MAX_BACKUP_BYTES -> driveDao.setState(uid, row.projectId, BackupState.SKIPPED)
                else -> {
                    driveDao.setState(uid, row.projectId, BackupState.PENDING)
                    sizes[row.projectId] = file.length()
                }
            }
        }
        return sizes.entries.sortedBy { it.value }.map { it.key }
    }

    private fun List<DriveFile>?.newest() = this?.maxByOrNull { it.modifiedTime }

    private fun PdfDocumentEntity.lock() = lockHash.takeIf { isLocked }

    /** Returns false if the document is left out for now because it failed before. */
    private suspend fun backUp(account: DriveAccount, projectId: String, client: DriveApi): Boolean {
        val uid = account.uid
        // Read again: it may have been deleted or changed since the pass was planned.
        val row = driveDao.find(uid, projectId)?.takeIf { it.state == BackupState.PENDING } ?: return true
        val doc = dao.getDocumentById(row.documentId) ?: return true
        val file = File(doc.uriString).takeIf { it.length() > 0 } ?: return true
        val fingerprint = fileFingerprint(file)
        val key = "$uid/$projectId"
        if (backoff.isWaiting(key, fingerprint)) return false

        val stored = try {
            val context = currentCoroutineContext()
            val pdf = LocalPdf.read(file) { context.ensureActive() }
            // Right before the upload: another phone may have been faster.
            val existing = client.list(driveFileName(projectId))
            val newest = existing.newest()
            when {
                newest == null -> client.upload(null, projectId, pdf, doc.lock())
                newest.holds(pdf) -> {
                    deleteCopies(client, existing, newest)
                    if (doc.isLocked && newest.lockHash != doc.lock()) client.setLock(newest.id, doc.lock())
                    newest
                }
                row.confirmedMd5 != null && newest.md5 == row.confirmedMd5 -> {
                    deleteCopies(client, existing, newest)
                    try {
                        client.upload(newest.id, projectId, pdf, doc.lock())
                    } catch (e: DriveNotFoundException) {
                        client.upload(null, projectId, pdf, doc.lock())
                    }
                }
                pdf.md5 == row.confirmedMd5 -> {
                    // Unchanged here, whatever the time of the file says, and different there.
                    driveDao.setConfirmed(uid, projectId, fingerprint, row.driveFileId ?: newest.id, pdf.md5, row.lockHash)
                    driveDao.setState(uid, projectId, BackupState.CONFLICT)
                    return true
                }
                // Two versions, and no way to tell which one the user wants: both are kept.
                else -> return backUp(account, cloud.giveOwnProject(uid, doc), client)
            }
        } catch (e: DriveException) {
            if (e !is DriveSignedOutException && e.driveProblem() == DriveProblem.FAILED) backoff.failed(key, fingerprint)
            throw e
        }
        backoff.succeeded(key)
        // Replaced meanwhile: the change has asked for another pass, which may update what is there now.
        val state = if (fileFingerprint(file) == fingerprint) BackupState.DONE else BackupState.PENDING
        driveDao.confirm(uid, projectId, fingerprint, stored.id, stored.md5, doc.lock(), state)
        return true
    }

    /** Deletes files that hold just what [kept] holds. One with anything else in it stays. */
    private suspend fun deleteCopies(client: DriveApi, existing: List<DriveFile>, kept: DriveFile) {
        for (copy in existing) if (copy.id != kept.id && copy.hasSameContentAs(kept)) attempt { client.delete(copy.id) }
    }

    companion object {
        private const val TAG = "DriveBackupEngine"

        // One at a time in the whole process.
        private val passes = Mutex()
        private val passRunning = MutableStateFlow(false)
        private val sharedBackoff = RetryBackoff(SystemClock::elapsedRealtime)

        fun create(context: Context): DriveBackupEngine {
            val app = context.applicationContext
            val database = FolioDatabase.getInstance(app)
            val authorizer = driveAuthorizer(app)
            val prefs = AppPreferencesRepository(app)
            return DriveBackupEngine(
                database.pdfDao(), database.driveBackupDao(), prefs,
                clientFor = { DriveClient(it, authorizer) },
                currentAccount = DriveSession::current,
                cloud = CloudDocuments(
                    PdfRepository(app, database.pdfDao()), database.pdfDao(), database.driveBackupDao(), prefs,
                    FirestoreProjectStore(CloudSyncRepository(app))
                )
            )
        }
    }
}

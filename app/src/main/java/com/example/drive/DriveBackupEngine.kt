package com.example.drive

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.cloud.CloudSyncRepository
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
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
    /** Whether the user has a cloud project with this id. Throws an IOException if that cannot be told now. */
    private val ownsProject: suspend (uid: String, projectId: String) -> Boolean,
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

    /**
     * Finds out which documents linked by an older version of the app are this user's: until then no row
     * says so. Returns false if that could not be told for all of them.
     */
    suspend fun claimDocuments(account: DriveAccount): Boolean = withContext(Dispatchers.IO) {
        val known = driveDao.knownProjects().toSet()
        val unclaimed = newestPerProject().filterKeys { it !in known }
        var complete = true
        for ((projectId, doc) in unclaimed) {
            try {
                if (ownsProject(account.uid, projectId)) driveDao.claim(account.uid, projectId, doc.id)
            } catch (e: IOException) {
                complete = false
            }
        }
        complete
    }

    private suspend fun isEnabled(account: DriveAccount) = prefs.driveBackupFlow(account.uid).first().enabled == true

    /** The user signed out or switched the backup off during the pass. */
    private class PassEndedException : Exception()

    private suspend fun checkGoOn(account: DriveAccount, enabled: Boolean) {
        if (currentAccount()?.uid != account.uid || (enabled && !isEnabled(account))) throw PassEndedException()
    }

    /** Returns what kept documents from being backed up, or throws it if it concerns all of them. */
    private suspend fun reconcile(account: DriveAccount, enabled: Boolean): DriveProblem? {
        val claimed = !enabled || claimDocuments(account)
        val client = clientFor(account)
        val inDrive = client.list().groupBy { it.name }

        for (row in driveDao.all(account.uid).filter { it.state == BackupState.DELETE }) {
            checkGoOn(account, enabled)
            // Read again: it may have been linked again meanwhile.
            if (driveDao.find(account.uid, row.projectId)?.state != BackupState.DELETE) continue
            val listed = inDrive[driveFileName(row.projectId)].orEmpty().map { it.id }
            for (id in (listed + listOfNotNull(row.driveFileId)).distinct()) client.delete(id)
            driveDao.deletionDone(account.uid, row.projectId)
        }
        if (!enabled) return null

        var failed = false
        for (projectId in plan(account, inDrive)) {
            checkGoOn(account, enabled)
            try {
                if (!backUp(account, projectId, client, inDrive[driveFileName(projectId)].orEmpty())) failed = true
            } catch (e: DriveException) {
                if (e is DriveSignedOutException || e.driveProblem() != DriveProblem.FAILED) throw e
                Log.w(TAG, "Document not backed up: ${e.javaClass.simpleName}")
                failed = true
            }
        }
        return when {
            failed -> DriveProblem.FAILED
            !claimed -> DriveProblem.OFFLINE
            else -> null
        }
    }

    /**
     * The local document of every project. After a draft was rewritten there are two of them, and the
     * later one is what the project now is.
     */
    private suspend fun newestPerProject(): Map<String, PdfDocumentEntity> = dao.getLocalDocuments()
        .filter { isProjectId(it.cloudProjectId) && File(it.uriString).length() > 0 }
        .groupBy { it.cloudProjectId!! }
        .mapValues { (_, documents) -> documents.maxBy { it.id } }

    /** Marks what has to be uploaded, so that it is counted, and returns it. */
    private suspend fun plan(account: DriveAccount, inDrive: Map<String, List<DriveFile>>): List<String> {
        val rows = driveDao.all(account.uid).associateBy { it.projectId }
        return newestPerProject().mapNotNull { (projectId, doc) ->
            val row = rows[projectId]?.takeIf { it.state != BackupState.DELETE } ?: return@mapNotNull null
            val missing = inDrive[driveFileName(projectId)].isNullOrEmpty()
            if (missing && row.driveFileId != null && !ownsProject(account.uid, projectId)) {
                // Deleted on another phone: a new backup would belong to nothing.
                driveDao.forget(account.uid, projectId)
                return@mapNotNull null
            }
            val file = File(doc.uriString)
            val fingerprint = fileFingerprint(file)
            val current = row.fingerprint == fingerprint && row.documentId == doc.id
            if (current && (row.state == BackupState.SKIPPED || row.state == BackupState.DONE && !missing)) {
                return@mapNotNull null
            }
            if (file.length() > MAX_BACKUP_BYTES) {
                driveDao.setState(account.uid, projectId, doc.id, BackupState.SKIPPED, fingerprint)
                return@mapNotNull null
            }
            driveDao.setState(account.uid, projectId, doc.id, BackupState.PENDING, null)
            projectId
        }
    }

    /** Returns false if the document is left out for now because it failed before. */
    private suspend fun backUp(account: DriveAccount, projectId: String, client: DriveApi, existing: List<DriveFile>): Boolean {
        // Read again: it may have been deleted or changed since the pass was planned.
        val row = driveDao.find(account.uid, projectId)?.takeIf { it.state == BackupState.PENDING } ?: return true
        val doc = dao.getDocumentById(row.documentId) ?: return true
        val file = File(doc.uriString).takeIf { it.length() > 0 } ?: return true
        val fingerprint = fileFingerprint(file)
        val key = "${account.uid}/$projectId"
        if (backoff.isWaiting(key, fingerprint)) return false

        val stored = try {
            val context = currentCoroutineContext()
            val pdf = LocalPdf.read(file) { context.ensureActive() }
            val newest = existing.maxByOrNull { it.modifiedTime }
            when {
                newest == null -> client.upload(null, projectId, pdf)
                newest.holds(pdf) -> newest
                else -> try {
                    client.upload(newest.id, projectId, pdf)
                } catch (e: DriveNotFoundException) {
                    client.upload(null, projectId, pdf)
                }
            }
        } catch (e: DriveException) {
            if (e !is DriveSignedOutException && e.driveProblem() == DriveProblem.FAILED) backoff.failed(key, fingerprint)
            throw e
        }
        backoff.succeeded(key)
        for (duplicate in existing) if (duplicate.id != stored.id) client.delete(duplicate.id)
        if (fileFingerprint(file) == fingerprint) {
            driveDao.markDone(account.uid, projectId, doc.id, fingerprint, stored.id)
        } else {
            // Replaced meanwhile. The change has asked for another pass.
            driveDao.setDriveFile(account.uid, projectId, stored.id)
        }
        return true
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
            return DriveBackupEngine(
                database.pdfDao(), database.driveBackupDao(), AppPreferencesRepository(app),
                clientFor = { DriveClient(it, authorizer) },
                currentAccount = DriveSession::current,
                ownsProject = { uid, projectId -> CloudSyncRepository(app).hasProject(uid, projectId) }
            )
        }
    }
}

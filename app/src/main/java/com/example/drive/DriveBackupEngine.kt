package com.example.drive

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudRefusedException
import com.example.cloud.CloudUnreachableException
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
                var retry = false
                val problem = try {
                    val trouble = reconcile(account, enabled)
                    retry = trouble.offline
                    when {
                        trouble.failed -> DriveProblem.FAILED
                        trouble.offline -> DriveProblem.OFFLINE
                        else -> null
                    }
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
                } catch (e: Exception) {
                    // Not expected, but it must not pass for a backup. The message could name a document.
                    Log.w(TAG, "Pass failed: ${e.javaClass.simpleName}")
                    DriveProblem.FAILED
                }
                if (isEnabled(account)) {
                    prefs.setDriveProblem(account.uid, problem)
                    if (problem == null) prefs.setDriveLastBackup(account.uid, System.currentTimeMillis())
                }
                if (retry || problem == DriveProblem.OFFLINE) PassResult.RETRY else PassResult.DONE
            } finally {
                passRunning.value = false
            }
        }
    }

    /**
     * Compares the rows with [projectIds], a list of the user's projects that the server confirmed. A backup
     * whose project was deleted on another phone cannot be restored any more, even while its file is still in
     * Drive. The list may be a moment old, so the cloud is asked about each project that seems gone.
     */
    suspend fun checkProjects(account: DriveAccount, projectIds: Set<String>): Unit = withContext(Dispatchers.IO) {
        passes.withLock {
            for (row in driveDao.all(account.uid)) {
                if (row.state.isDeletion || row.state == BackupState.UNLINKED) continue
                val wasGone = row.state == BackupState.GONE
                if (wasGone != (row.projectId in projectIds)) continue
                if (currentAccount()?.uid != account.uid) return@withLock
                val isGone = try {
                    cloud.sourceTypeOf(account.uid, row.projectId) == null
                } catch (e: CloudUnreachableException) {
                    return@withLock
                } catch (e: CloudRefusedException) {
                    continue
                }
                if (isGone != wasGone) {
                    driveDao.setState(account.uid, row.projectId, if (isGone) BackupState.GONE else BackupState.PENDING)
                }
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

    /** What went wrong with single documents, while the pass went on. */
    private class Trouble {
        /** Something failed that waiting does not help. */
        var failed = false

        /** The cloud did not answer about something. */
        var offline = false

        /** Projects whose backup must not be changed for now. */
        val held = mutableSetOf<String>()

        private var unansweredInARow = 0

        /** Asks the cloud, unless it has not been answering at all. */
        inline fun <T> ask(question: () -> T): T {
            if (unansweredInARow >= MAX_UNANSWERED) throw CloudUnreachableException()
            return try {
                question().also { unansweredInARow = 0 }
            } catch (e: CloudUnreachableException) {
                unansweredInARow++
                throw e
            }
        }

        /** Returns whether [action] worked for one document. Throws what concerns all of them. */
        inline fun attempt(action: () -> Unit): Boolean {
            try {
                action()
                return true
            } catch (e: CloudUnreachableException) {
                offline = true
            } catch (e: CloudRefusedException) {
                failed = true
            } catch (e: DriveException) {
                if (e is DriveSignedOutException || e.driveProblem() != DriveProblem.FAILED) throw e
                Log.w(TAG, "One file failed: ${e.javaClass.simpleName}")
                failed = true
            }
            return false
        }
    }

    /**
     * Gives every document of the user a cloud project that stands for it alone, and a row that says so.
     * Documents linked by older versions have no row yet, and may share a project or be a made-up PDF.
     */
    private suspend fun linkDocuments(account: DriveAccount, trouble: Trouble) {
        val uid = account.uid
        val (linked, unlinked) = dao.getLocalDocuments().filter { File(it.uriString).length() > 0 }
            .partition { isProjectId(it.cloudProjectId) }
        for (doc in unlinked) {
            checkGoOn(account, true)
            trouble.attempt { trouble.ask { cloud.sync(uid, doc) } }
        }

        val known = driveDao.knownProjects().toSet()
        for ((projectId, documents) in linked.groupBy { it.cloudProjectId!! }) {
            checkGoOn(account, true)
            val row = driveDao.find(uid, projectId)
            // Another user's, or about to be deleted.
            if (row == null && projectId in known || row?.state?.isDeletion == true) continue
            // The usual case, for which the cloud is not asked.
            if (row != null && documents.all { it.id == row.documentId }) continue
            val settled = trouble.attempt {
                val type = trouble.ask { cloud.sourceTypeOf(uid, projectId) }
                if (type == null && row == null) return@attempt // Not in this user's account.
                val (other, real) = documents.partition { it.isFakeTextPdf(type, linked = it.id == row?.documentId) }
                val owner = when {
                    // Even if its file is missing for now.
                    row != null && dao.getDocumentById(row.documentId) != null -> row.documentId
                    else -> real.maxByOrNull { it.id }?.id?.also { driveDao.claim(uid, projectId, it) }
                }
                // Text that the user wrote over a scan looks like a made-up PDF, but is known to be the user's.
                val written = other.filter { uid in driveDao.keptFor(unlinkedKey(it.id)) }
                for (doc in real + written) if (doc.id != owner) trouble.ask { cloud.giveOwnProject(uid, doc) }
            }
            // The other document's only backup may be the one that would be replaced.
            if (!settled) trouble.held += projectId
        }
    }

    private suspend fun reconcile(account: DriveAccount, enabled: Boolean): Trouble {
        val trouble = Trouble()
        if (enabled) linkDocuments(account, trouble)
        val client = clientFor(account)
        val inDrive = client.list().groupBy { it.name }

        for (row in driveDao.all(account.uid).filter { it.state.isDeletion }) {
            checkGoOn(account, enabled)
            // Read again: it may have been linked again meanwhile.
            val now = driveDao.find(account.uid, row.projectId)?.takeIf { it.state.isDeletion } ?: continue
            trouble.attempt { delete(account, now, client, trouble) }
        }
        if (!enabled) return trouble

        for (projectId in plan(account, client, inDrive, trouble)) {
            if (projectId in trouble.held) continue
            checkGoOn(account, enabled)
            trouble.attempt { if (!backUp(account, projectId, client, trouble)) trouble.failed = true }
        }
        return trouble
    }

    /** Carries out a queued deletion. Drive is asked again, as much may have happened since. */
    private suspend fun delete(account: DriveAccount, row: DriveBackupEntity, client: DriveApi, trouble: Trouble) {
        val files = client.list(driveFileName(row.projectId))
        if (row.state == BackupState.DELETE) {
            for (id in (files.map { it.id } + listOfNotNull(row.driveFileId)).distinct()) client.delete(id)
        } else if (files.all { row.confirmedMd5 != null && it.md5 == row.confirmedMd5 }) {
            for (file in files) client.delete(file.id)
            trouble.ask { cloud.deleteProjectEntry(account.uid, row.projectId) }
        }
        // Otherwise another phone made a version that this one never had. It stays, with its project.
        driveDao.deletionDone(account.uid, row.projectId, row.state)
    }

    /**
     * Compares every row with its file and with Drive, and returns the projects to upload, the smallest
     * first. A row is only DONE while Drive holds the very version that was confirmed.
     */
    private suspend fun plan(
        account: DriveAccount, client: DriveApi, inDrive: Map<String, List<DriveFile>>, trouble: Trouble
    ): List<String> {
        val uid = account.uid
        val sizes = mutableMapOf<String, Long>()
        for (row in driveDao.all(uid).filter { !it.state.isDeletion }) trouble.attempt {
            // Whatever Drive still has: without its project it cannot be restored.
            if (row.state == BackupState.GONE) return@attempt
            val doc = dao.getDocumentById(row.documentId)?.takeIf { it.cloudProjectId == row.projectId } ?: return@attempt
            val file = File(doc.uriString).takeIf { it.length() > 0 } ?: return@attempt
            val newest = inDrive[driveFileName(row.projectId)].newest()
            if (newest == null && row.driveFileId != null) {
                // What Drive no longer has is not backed up, whatever the cloud says next.
                driveDao.setState(uid, row.projectId, BackupState.PENDING)
                if (trouble.ask { cloud.sourceTypeOf(uid, row.projectId) } == null) {
                    // Deleted on another phone: a new backup would belong to nothing.
                    driveDao.setState(uid, row.projectId, BackupState.GONE)
                    return@attempt
                }
            }
            val unchanged = row.confirmedMd5 != null && row.fingerprint == fileFingerprint(file)
            when {
                unchanged && newest != null && newest.md5 == row.confirmedMd5 -> {
                    driveDao.setState(uid, row.projectId, BackupState.DONE)
                    if (doc.lock() != row.lockHash) {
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
    private suspend fun backUp(account: DriveAccount, projectId: String, client: DriveApi, trouble: Trouble): Boolean {
        repeat(MAX_READS - 1) {
            try {
                return backUpAsItIs(account, projectId, client, trouble)
            } catch (e: DriveFileChangedException) {
                // Read again: the new content is what has to be backed up.
            }
        }
        return backUpAsItIs(account, projectId, client, trouble)
    }

    private suspend fun backUpAsItIs(account: DriveAccount, projectId: String, client: DriveApi, trouble: Trouble): Boolean {
        val uid = account.uid
        // Read again: it may have been deleted or changed since the pass was planned.
        val row = driveDao.find(uid, projectId)?.takeIf { it.state == BackupState.PENDING } ?: return true
        val doc = dao.getDocumentById(row.documentId) ?: return true
        val file = File(doc.uriString).takeIf { it.length() > 0 } ?: return true
        val fingerprint = fileFingerprint(file)
        val key = "$uid/$projectId"
        if (backoff.isWaiting(key, fingerprint)) return false

        // What Drive notes of the lock. An upload that began earlier may have brought an older one.
        var lock: String? = null
        val stored = try {
            val context = currentCoroutineContext()
            val pdf = LocalPdf.read(file) { context.ensureActive() }
            // Right before the upload: another phone may have been faster.
            val existing = client.list(driveFileName(projectId))
            val newest = existing.newest()
            when {
                newest == null -> client.upload(null, projectId, pdf, doc.lock()).also { lock = it.lockHash }
                newest.holds(pdf) -> {
                    deleteCopies(client, existing, newest)
                    // Another phone's lock is only changed by one that changed its own.
                    if (doc.lock() != row.lockHash) client.setLock(newest.id, doc.lock())
                    lock = doc.lock()
                    newest
                }
                row.confirmedMd5 != null && newest.md5 == row.confirmedMd5 -> {
                    deleteCopies(client, existing, newest)
                    try {
                        client.upload(newest.id, projectId, pdf, doc.lock())
                    } catch (e: DriveNotFoundException) {
                        client.upload(null, projectId, pdf, doc.lock())
                    }.also { lock = it.lockHash }
                }
                pdf.md5 == row.confirmedMd5 -> {
                    // Unchanged here, whatever the time of the file says, and different there.
                    driveDao.setConfirmed(uid, projectId, fingerprint, row.driveFileId ?: newest.id, pdf.md5, row.lockHash)
                    driveDao.setState(uid, projectId, BackupState.CONFLICT)
                    return true
                }
                // Two versions, and no way to tell which one the user wants: both are kept.
                else -> {
                    val own = trouble.ask { cloud.giveOwnProject(uid, doc) } ?: return true
                    return backUp(account, own, client, trouble)
                }
            }
        } catch (e: DriveException) {
            val ofThisVersion = e !is DriveSignedOutException && e !is DriveFileChangedException
            if (ofThisVersion && e.driveProblem() == DriveProblem.FAILED) backoff.failed(key, fingerprint)
            throw e
        }
        backoff.succeeded(key)
        // Replaced meanwhile: the change has asked for another pass, which may update what is there now.
        val state = if (fileFingerprint(file) == fingerprint) BackupState.DONE else BackupState.PENDING
        driveDao.confirm(uid, projectId, fingerprint, stored.id, stored.md5, lock, state)
        return true
    }

    /** Deletes files that hold just what [kept] holds. One with anything else in it stays. */
    private suspend fun deleteCopies(client: DriveApi, existing: List<DriveFile>, kept: DriveFile) {
        for (copy in existing) if (copy.id != kept.id && copy.hasSameContentAs(kept)) {
            try {
                client.delete(copy.id)
            } catch (e: DriveRejectedException) {
                Log.w(TAG, "A copy was not deleted") // It does no harm.
            }
        }
    }

    companion object {
        private const val TAG = "DriveBackupEngine"

        /** After this many questions without an answer the cloud is not asked again in the same pass. */
        private const val MAX_UNANSWERED = 3

        /** How often a file is read in one pass if it keeps changing. */
        private const val MAX_READS = 3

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

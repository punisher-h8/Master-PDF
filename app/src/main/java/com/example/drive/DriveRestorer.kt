package com.example.drive

import android.content.Context
import android.util.Log
import com.example.cloud.CloudPdfProject
import com.example.data.PdfRepository
import com.example.data.UnreadablePdfException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** What [DriveRestorer.restoreAll] did. */
data class RestoreSummary(val restored: Int, val total: Int)

/** Brings backed-up PDFs back to the phone. Errors are those of [DriveApi], or [UnreadablePdfException]. */
class DriveRestorer(
    context: Context,
    private val repository: PdfRepository,
    private val clientFor: (DriveAccount) -> DriveApi,
    private val currentAccount: () -> DriveAccount?
) {
    // Beside the library, so that the finished file only has to be renamed.
    private val tempFolder = File(context.applicationContext.filesDir, "drive-restore")

    /** The id of the document of [project], restored if it is not on the phone. Null if there is no backup. */
    suspend fun restore(account: DriveAccount, project: CloudPdfProject): Long? = withContext(Dispatchers.IO) {
        repository.localDocumentOf(account.uid, project)?.let { return@withContext it }
        if (!isProjectId(project.id)) return@withContext null
        val client = clientFor(account)
        val backup = client.list(driveFileName(project.id)).maxByOrNull { it.modifiedTime } ?: return@withContext null
        fetch(client, account, project, backup)
    }

    /** Those of [projects] that are not on the phone, each with its backup. */
    suspend fun missing(account: DriveAccount, projects: List<CloudPdfProject>): List<Pair<CloudPdfProject, DriveFile>> =
        withContext(Dispatchers.IO) { missing(clientFor(account), account, projects) }

    private suspend fun missing(client: DriveApi, account: DriveAccount, projects: List<CloudPdfProject>): List<Pair<CloudPdfProject, DriveFile>> {
        val absent = projects.filter { isProjectId(it.id) && repository.localDocumentOf(account.uid, it) == null }
        if (absent.isEmpty()) return emptyList()
        val backups = client.list().groupBy { it.name }
        return absent.mapNotNull { project ->
            backups[driveFileName(project.id)]?.maxBy { it.modifiedTime }?.let { project to it }
        }
    }

    /**
     * Restores everything that is missing. A damaged backup is left out; an error that concerns all of them
     * is thrown. [onProgress] is told how many are back: before the first and after each.
     */
    suspend fun restoreAll(
        account: DriveAccount,
        projects: List<CloudPdfProject>,
        onProgress: (restored: Int, total: Int) -> Unit
    ): RestoreSummary = withContext(Dispatchers.IO) {
        val client = clientFor(account)
        val missing = missing(client, account, projects)
        var restored = 0
        onProgress(0, missing.size)
        for ((project, backup) in missing) {
            try {
                if (fetch(client, account, project, backup) == null) break
                restored++
            } catch (e: DriveException) {
                if (e is DriveNoSpaceException || e is DriveSignedOutException || e.driveProblem() != DriveProblem.FAILED) throw e
                Log.w(TAG, "Not restored: ${e.javaClass.simpleName}")
            } catch (e: UnreadablePdfException) {
                Log.w(TAG, "Not restored: unreadable")
            }
            onProgress(restored, missing.size)
        }
        RestoreSummary(restored, missing.size)
    }

    /** Null if the user signed out meanwhile. */
    private suspend fun fetch(client: DriveApi, account: DriveAccount, project: CloudPdfProject, backup: DriveFile): Long? =
        restores.withLock {
            // Someone else may have been faster.
            repository.localDocumentOf(account.uid, project)?.let { return@withLock it }
            if (currentAccount()?.uid != account.uid) return@withLock null
            repository.linkIdentical(project, account.uid, backup)?.let { return@withLock it }
            tempFolder.deleteRecursively() // What a crash left behind.
            tempFolder.mkdirs()
            val temp = File.createTempFile("restore-", ".part", tempFolder)
            try {
                client.download(backup, temp)
                if (currentAccount()?.uid != account.uid) return@withLock null
                repository.addRestoredPdf(temp, project, account.uid, backup)
            } finally {
                temp.delete()
            }
        }

    private companion object {
        const val TAG = "DriveRestorer"

        // One at a time in the whole process, so that nothing is restored twice.
        val restores = Mutex()
    }
}

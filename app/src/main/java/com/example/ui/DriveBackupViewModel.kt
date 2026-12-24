package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.cloud.CloudPdfProject
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.drive.BackupState
import com.example.drive.DriveAccount
import com.example.drive.DriveAuthorizer
import com.example.drive.DriveBackupDao
import com.example.drive.DriveBackupEngine
import com.example.drive.DriveBackupEntity
import com.example.drive.DriveBackupScheduler
import com.example.drive.DriveClient
import com.example.drive.DrivePermissionException
import com.example.drive.DriveProblem
import com.example.drive.DriveRestorer
import com.example.drive.DriveSession
import com.example.drive.driveAuthorizer
import com.example.drive.fileFingerprint
import com.example.drive.unmeteredNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class DriveBackupUiState(
    /** Nothing has been read yet. */
    val loading: Boolean = false,
    val enabled: Boolean = false,
    /** The documents whose file, as it is now, is in Drive. */
    val backedUpDocuments: Set<Long> = emptySet(),
    val total: Int = 0,
    /** Too large to be backed up. */
    val skipped: Int = 0,
    val lastBackupAt: Long? = null,
    val problem: DriveProblem? = null,
    val running: Boolean = false,
    /** Whether there is a network that backups may use. */
    val wifi: Boolean = true,
    /** Cloud projects with a backup that are not on this phone. */
    val restorable: Int = 0,
    val activity: DriveActivity? = null,
    val waitingForUser: Boolean = false,
    val progress: DriveRestoreProgress? = null,
    val message: DriveMessage? = null
) {
    val backedUp: Int get() = backedUpDocuments.size
    val waiting: Int get() = total - backedUp - skipped
    val busy: Boolean get() = activity != null && !waitingForUser

    /** Whether "synced" is true of the PDF files too. */
    val everythingBackedUp: Boolean get() = enabled && total > 0 && backedUp == total
}

/** Backup to and restore from the signed-in user's Drive. */
class DriveBackupViewModel internal constructor(
    private val app: Context,
    private val account: DriveAccount,
    private val repository: PdfRepository,
    driveDao: DriveBackupDao,
    private val prefs: AppPreferencesRepository,
    private val engine: DriveBackupEngine,
    private val restorer: DriveRestorer,
    private val authorizer: DriveAuthorizer,
    private val work: DriveBackupWork,
    private val projects: Flow<List<CloudPdfProject>>,
    private val unmetered: Flow<Boolean>
) : ViewModel() {

    private class Counts(val backedUp: Set<Long>, val total: Int, val skipped: Int)

    /** The projects with a backup, as far as they were looked for. */
    private val inDrive = MutableStateFlow<Set<String>>(emptySet())
    private val lookedFor = mutableSetOf<String>()

    private val counts = combine(repository.allDocuments, driveDao.observe(account.uid), ::count).flowOn(Dispatchers.IO)

    private val absent = combine(projects, repository.allDocuments) { projects, documents ->
        val present = documents.filter { it.cloudProjectId != null && File(it.uriString).exists() }
            .map { it.cloudProjectId }.toSet()
        projects.map { it.id }.filter { it !in present }.toSet()
    }.flowOn(Dispatchers.IO)

    private val now = combine(engine.running, unmetered, absent, inDrive) { running, wifi, absent, inDrive ->
        DriveBackupUiState(running = running, wifi = wifi, restorable = absent.count { it in inDrive })
    }

    val state: StateFlow<DriveBackupUiState> = combine(
        prefs.driveBackupFlow(account.uid), counts, now, work.status
    ) { settings, counts, now, status ->
        now.copy(
            enabled = settings.enabled == true,
            backedUpDocuments = counts.backedUp,
            total = counts.total,
            skipped = counts.skipped,
            lastBackupAt = settings.lastBackupAt,
            problem = settings.problem,
            activity = status.activity,
            waitingForUser = status.waitingForUser,
            progress = status.progress,
            message = status.message
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DriveBackupUiState(loading = true))

    init {
        viewModelScope.launch { absent.collect { lookForBackups(it) } }
    }

    private fun count(documents: List<PdfDocumentEntity>, rows: List<DriveBackupEntity>): Counts {
        val newest = documents.filter { it.cloudProjectId != null }.groupBy { it.cloudProjectId }
            .mapValues { (_, twins) -> twins.maxBy { it.id } }
        val backedUp = mutableSetOf<Long>()
        var total = 0
        var skipped = 0
        for (row in rows) {
            val doc = newest[row.projectId]?.takeIf { row.state != BackupState.DELETE } ?: continue
            val file = File(doc.uriString)
            if (file.length() == 0L) continue
            total++
            if (row.documentId != doc.id || row.fingerprint != fileFingerprint(file)) continue
            if (row.state == BackupState.DONE) backedUp += doc.id
            if (row.state == BackupState.SKIPPED) skipped++
        }
        return Counts(backedUp, total, skipped)
    }

    /** Finds out which of the projects that are not on this phone have a backup. Never asks for anything. */
    private suspend fun lookForBackups(absent: Set<String>) {
        if (lookedFor.containsAll(absent)) return
        try {
            val found = restorer.missing(account, projects.first().filter { it.id in absent })
            lookedFor += absent
            inDrive.value += found.map { it.first.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No permission yet or no connection: that is only a problem once the user wants something.
            Log.w(TAG, "Backups not looked for: ${e.javaClass.simpleName}")
        }
    }

    /** Looks again, when the settings are opened or Drive has just become accessible. */
    fun refresh() {
        viewModelScope.launch {
            lookedFor.clear()
            lookForBackups(absent.first())
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled) return enable()
        work.scope.launch {
            prefs.setDriveBackupEnabled(account.uid, false)
            DriveBackupScheduler.cancelAll(app)
            // Deletions still have to reach Drive.
            DriveBackupScheduler.requestSoon(app)
        }
    }

    /** Also the way to give the permission again. */
    fun enable() = work.run(DriveActivity.ENABLING) {
        if (authorize() == Access.DECLINED) return@run work.show(DriveMessage.DECLINED)
        switchOn()
        engine.claimDocuments(account)
    }

    fun backUpNow() {
        engine.forgetFailures()
        DriveBackupScheduler.runNow(app)
    }

    /** Opens the document of a cloud project, restoring it first if it is not on this phone. */
    fun openProject(project: CloudPdfProject) = work.run(DriveActivity.OPENING) {
        repository.localDocumentOf(project.id)?.let { return@run work.open(it) }
        val access = authorize()
        if (access == Access.DECLINED) return@run work.show(DriveMessage.RESTORE_NEEDS_PERMISSION)
        val restored = restorer.restore(account, project)
        if (access == Access.JUST_GRANTED || restored != null) switchOnIfNew()
        val id = restored ?: repository.rebuildFromText(account.uid, project)?.getOrThrow()?.id
        if (id != null) work.open(id) else work.show(DriveMessage.NEVER_BACKED_UP)
    }

    fun restoreAll() = work.run(DriveActivity.RESTORING) {
        if (!unmetered.first()) return@run work.show(DriveMessage.WIFI_NEEDED)
        if (authorize() == Access.DECLINED) return@run work.show(DriveMessage.RESTORE_NEEDS_PERMISSION)
        switchOnIfNew()
        val result = restorer.restoreAll(account, projects.first(), work::restored)
        if (result.restored < result.total) work.show(DriveMessage.SOME_NOT_RESTORED)
    }

    /** The user has left the settings: a message then would be stale on the next visit. */
    fun messageSeen() = work.show(null)

    private enum class Access { GRANTED, JUST_GRANTED, DECLINED }

    /** Makes sure the app may use the user's Drive, asking for it if needed. */
    private suspend fun authorize(): Access {
        try {
            authorizer.token(account)
            return Access.GRANTED
        } catch (e: DrivePermissionException) {
            val screen = e.consent ?: throw e
            if (!work.askConsent(screen)) return Access.DECLINED
        }
        // Whether the box for Drive was ticked is only known now.
        try {
            authorizer.token(account)
        } catch (e: DrivePermissionException) {
            return Access.DECLINED
        }
        prefs.setDriveProblem(account.uid, null)
        DriveBackupScheduler.runNow(app)
        refresh()
        return Access.JUST_GRANTED
    }

    /** On a new phone, whoever restores a backup wants to go on having one. */
    private suspend fun switchOnIfNew() {
        if (prefs.driveBackupFlow(account.uid).first().enabled == null) switchOn()
    }

    private suspend fun switchOn() {
        prefs.setDriveBackupEnabled(account.uid, true)
        DriveBackupScheduler.ensureDaily(app)
        DriveBackupScheduler.runNow(app)
    }

    class Factory(
        context: Context,
        private val account: DriveAccount,
        private val repository: PdfRepository,
        private val projects: Flow<List<CloudPdfProject>>
    ) : ViewModelProvider.Factory {
        private val app = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val authorizer = driveAuthorizer(app)
            return DriveBackupViewModel(
                app, account, repository,
                FolioDatabase.getInstance(app).driveBackupDao(),
                AppPreferencesRepository(app),
                DriveBackupEngine.create(app),
                DriveRestorer(app, repository, { DriveClient(it, authorizer) }, DriveSession::current),
                authorizer,
                DriveBackupWork.shared,
                projects,
                unmeteredNetwork(app)
            ) as T
        }
    }

    private companion object {
        const val TAG = "DriveBackupViewModel"
    }
}

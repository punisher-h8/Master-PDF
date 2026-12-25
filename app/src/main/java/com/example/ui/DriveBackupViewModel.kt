package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.cloud.CloudPdfProject
import com.example.cloud.CloudProjectList
import com.example.cloud.isFakeTextPdf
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
import com.example.drive.MAX_BACKUP_BYTES
import com.example.drive.driveAuthorizer
import com.example.drive.fileFingerprint
import com.example.drive.unlinkedKey
import com.example.drive.unmeteredNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

data class DriveBackupUiState(
    /** Nothing has been read yet. */
    val loading: Boolean = false,
    val enabled: Boolean = false,
    /** The documents whose file, as it is now, is in Drive. */
    val backedUpDocuments: Set<Long> = emptySet(),
    /** Every PDF of this user on the phone, whether it could be linked to the account or not. */
    val total: Int = 0,
    /** Too large to be backed up. */
    val skipped: Int = 0,
    /** Drive has another version, which this phone did not make. */
    val conflicts: Int = 0,
    /** Deleted from the account on another device. */
    val gone: Int = 0,
    /** Their titles. */
    val conflictTitles: List<String> = emptyList(),
    /** Documents of a project that is not in the user's account. */
    val notLinked: Int = 0,
    /** Documents of other users of this phone. They are not in [total]. */
    val foreign: Int = 0,
    /** Cloud projects that are about to be deleted. */
    val deleting: Set<String> = emptySet(),
    val lastBackupAt: Long? = null,
    val problem: DriveProblem? = null,
    val running: Boolean = false,
    /** Whether there is a network that backups may use. */
    val wifi: Boolean = true,
    /** Cloud projects with a backup that are not on this phone. */
    val restorable: Int = 0,
    /** Cloud projects whose PDF is not on this phone, with a backup or without. */
    val notOnPhone: Int = 0,
    /** Whether it is known which of those have a backup. */
    val backupsKnown: Boolean = false,
    /** The cloud project that is being opened. */
    val openingProject: String? = null,
    val activity: DriveActivity? = null,
    val waitingForUser: Boolean = false,
    val progress: DriveRestoreProgress? = null,
    val message: DriveMessage? = null,
    val messageAnnounced: Boolean = false
) {
    val backedUp: Int get() = backedUpDocuments.size
    val waiting: Int get() = total - backedUp - skipped - conflicts - gone - notLinked
    val busy: Boolean get() = activity != null && !waitingForUser

    /** Whether "synced" is true of the PDF files too. */
    val everythingBackedUp: Boolean get() = enabled && total > 0 && backedUp == total && foreign == 0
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
    private val projects: Flow<CloudProjectList>,
    private val unmetered: Flow<Boolean>,
    private val projectsTimeoutMs: Long = 10_000
) : ViewModel() {

    /** The user's library as it is on this phone. [absent] are the cloud projects without their PDF here. */
    private class Local(
        val backedUp: Set<Long>, val total: Int, val skipped: Int, val conflicts: List<String>, val gone: Int,
        val notLinked: Int, val foreign: Int, val deleting: Set<String>, val absent: Set<String>
    )

    /** The projects that were looked for in Drive, and those of them that have a backup. */
    private class Lookup(val lookedFor: Set<String> = emptySet(), val found: Set<String> = emptySet())

    private val lookup = MutableStateFlow(Lookup())

    // Null until they are known.
    private val knownProjects = projects.map<CloudProjectList, CloudProjectList?> { it }.onStart { emit(null) }

    private val local = combine(
        repository.allDocuments, driveDao.observe(account.uid), driveDao.observeForeignProjects(account.uid),
        knownProjects, ::count
    ).flowOn(Dispatchers.IO)

    private val now = combine(engine.running, unmetered, local, lookup) { running, wifi, local, lookup ->
        DriveBackupUiState(
            backedUpDocuments = local.backedUp,
            total = local.total,
            skipped = local.skipped,
            conflicts = local.conflicts.size,
            conflictTitles = local.conflicts,
            notLinked = local.notLinked,
            foreign = local.foreign,
            deleting = local.deleting,
            gone = local.gone,
            running = running,
            wifi = wifi,
            notOnPhone = local.absent.size,
            restorable = local.absent.count { it in lookup.found },
            backupsKnown = lookup.lookedFor.containsAll(local.absent)
        )
    }

    val state: StateFlow<DriveBackupUiState> = combine(
        prefs.driveBackupFlow(account.uid), now, work.status
    ) { settings, now, status ->
        now.copy(
            enabled = settings.enabled == true,
            lastBackupAt = settings.lastBackupAt,
            problem = settings.problem,
            activity = status.activity,
            waitingForUser = status.waitingForUser,
            progress = status.progress,
            openingProject = status.projectId.takeIf { status.activity == DriveActivity.OPENING },
            message = status.message,
            messageAnnounced = status.announced
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DriveBackupUiState(loading = true))

    /** Rows that do not agree with a list of projects the server confirmed. */
    private class Mismatch(val projectIds: Set<String>, val rows: Set<Pair<String, Boolean>>) {
        // The same rows need no second look.
        override fun equals(other: Any?) = other is Mismatch && other.rows == rows
        override fun hashCode() = rows.hashCode()
    }

    private val mismatches = combine(projects, driveDao.observe(account.uid)) { list, rows ->
        val ids = list.projects.map { it.id }.toSet()
        val differing = rows.filter {
            !it.state.isDeletion && it.state != BackupState.UNLINKED && (it.state == BackupState.GONE) == (it.projectId in ids)
        }
        Mismatch(ids, if (list.confirmed) differing.map { it.projectId to (it.state == BackupState.GONE) }.toSet() else emptySet())
    }.distinctUntilChanged()

    init {
        viewModelScope.launch {
            mismatches.collect { if (it.rows.isNotEmpty()) engine.checkProjects(account, it.projectIds) }
        }
        viewModelScope.launch { local.map { it.absent }.distinctUntilChanged().collect { lookForBackups(it) } }
    }

    private fun count(
        documents: List<PdfDocumentEntity>, rows: List<DriveBackupEntity>, foreign: List<String>, list: CloudProjectList?
    ): Local {
        val rowOf = rows.associateBy { it.projectId }
        val typeOf = list?.projects?.associate { it.id to it.sourceType }
        val others = foreign.toSet()
        val backedUp = mutableSetOf<Long>()
        val present = mutableSetOf<String>()
        var total = 0
        var skipped = 0
        var notLinked = 0
        var foreignDocuments = 0
        // Only then does a missing project mean anything.
        val confirmedIds = typeOf?.keys?.takeIf { list?.confirmed == true }
        val conflicts = mutableListOf<String>()
        var gone = 0
        for (doc in documents) {
            val file = File(doc.uriString)
            if (!doc.isLocalFile || file.length() == 0L) continue
            val projectId = doc.cloudProjectId
            val row = rowOf[projectId]
            val own = row?.takeIf { it.documentId == doc.id }
            if (projectId in others || projectId == null && unlinkedKey(doc.id) in others) {
                foreignDocuments++
                continue
            }
            if (projectId != null) {
                if (doc.isFakeTextPdf(typeOf?.get(projectId), linked = own != null)) {
                    // Unless the user wrote it, here and offline. It is still not what the project is.
                    if (unlinkedKey(doc.id) in rowOf) total++
                    continue
                }
                present += projectId
            }
            total++
            // Linked by an older version of the app, to a project that is not in this account.
            if (projectId != null && row == null && confirmedIds != null && projectId !in confirmedIds) {
                notLinked++
                continue
            }
            val current = own?.confirmedMd5 != null && own.fingerprint == fileFingerprint(file)
            // Deleted on another phone: nothing could be restored, even if Drive still has the file. One that
            // was only just linked may not be in the list yet, but that is not uploaded either.
            val projectGone = confirmedIds != null && projectId !in confirmedIds &&
                (own?.state == BackupState.DONE || own?.state == BackupState.CONFLICT)
            when {
                own?.state == BackupState.GONE || projectGone -> gone++
                own?.state == BackupState.DONE && current -> backedUp += doc.id
                own?.state == BackupState.CONFLICT && current -> conflicts += doc.title
                file.length() > MAX_BACKUP_BYTES -> skipped++
            }
        }
        val deleting = rows.filter { it.state.isDeletion }.map { it.projectId }.toSet()
        val absent = typeOf?.keys.orEmpty() - present - deleting
        return Local(backedUp, total, skipped, conflicts, gone, notLinked, foreignDocuments, deleting, absent)
    }

    /** Finds out which of the projects that are not on this phone have a backup. Never asks for anything. */
    private suspend fun lookForBackups(absent: Set<String>) {
        if (lookup.value.lookedFor.containsAll(absent)) return
        try {
            val found = restorer.missing(account, currentProjects().filter { it.id in absent }).map { it.first.id }
            lookup.update { Lookup(it.lookedFor + absent, it.found + found) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No permission yet or no connection: that is only a problem once the user wants something.
            Log.w(TAG, "Backups not looked for: ${e.javaClass.simpleName}")
        }
    }

    /** Without those that are about to be deleted. Offline they may never come. */
    private suspend fun currentProjects(): List<CloudPdfProject> {
        val all = withTimeoutOrNull(projectsTimeoutMs) { projects.first() }?.projects ?: throw IOException("Projects not known")
        val deleting = local.first().deleting
        return all.filter { it.id !in deleting }
    }

    /** Looks again, when the settings are opened or Drive has just become accessible. */
    fun refresh() {
        viewModelScope.launch {
            lookup.value = Lookup(found = lookup.value.found)
            lookForBackups(local.first().absent)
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
    }

    fun backUpNow() {
        engine.forgetFailures()
        DriveBackupScheduler.runNow(app)
    }

    /** Opens the document of a cloud project, restoring it first if it is not on this phone. */
    fun openProject(project: CloudPdfProject) = work.run(DriveActivity.OPENING, project.id) {
        repository.localDocumentOf(account.uid, project)?.let { return@run open(it) }
        val access = authorize()
        if (access == Access.DECLINED) return@run work.show(DriveMessage.RESTORE_NEEDS_PERMISSION)
        val restored = restorer.restore(account, project)
        if (access == Access.JUST_GRANTED || restored != null) switchOnIfNew()
        val id = restored ?: repository.rebuildFromText(account.uid, project)?.getOrThrow()?.id
        if (id != null) open(id) else work.show(DriveMessage.NEVER_BACKED_UP)
    }

    private suspend fun open(documentId: Long) {
        repository.getDocumentById(documentId)?.let(work::open)
    }

    fun restoreAll() = work.run(DriveActivity.RESTORING) {
        if (!unmetered.first()) return@run work.show(DriveMessage.WIFI_NEEDED)
        val access = authorize()
        if (access == Access.DECLINED) return@run work.show(DriveMessage.RESTORE_NEEDS_PERMISSION)
        val result = restorer.restoreAll(account, currentProjects(), work::restored)
        if (access == Access.JUST_GRANTED || result.restored > 0) switchOnIfNew()
        when {
            result.total == 0 -> work.show(DriveMessage.NOTHING_TO_RESTORE)
            result.restored < result.total -> work.show(DriveMessage.SOME_NOT_RESTORED)
        }
    }

    /** The user has gone on to another screen: the message would be stale on the next visit. */
    fun messageSeen() = work.show(null)

    fun messageAnnounced() = work.messageAnnounced()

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
        private val projects: Flow<CloudProjectList>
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

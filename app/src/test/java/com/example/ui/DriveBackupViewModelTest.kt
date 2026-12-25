package com.example.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudPdfProject
import com.example.cloud.CloudProjectList
import com.example.cloud.FakeProjectStore
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.drive.DriveAccount
import com.example.drive.DriveAccountMissingException
import com.example.drive.BackupState
import com.example.drive.DriveBackupEngine
import com.example.drive.DriveBackupEntity
import com.example.drive.unlinkedKey
import com.example.drive.DriveChecksumException
import com.example.drive.DrivePermissionException
import com.example.drive.DriveProblem
import com.example.drive.DriveRestorer
import com.example.drive.FakeAuthorizer
import com.example.drive.FakeDrive
import com.example.drive.offline
import com.example.pdf.PdfSecurityAndToolsEngine
import com.example.sync.RetryBackoff
import com.example.sync.ShadowPdfReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfReader::class, ShadowPdfReader.ShadowPage::class])
class DriveBackupViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val account = DriveAccount("alice", "alice@example.com")
    private val drive = FakeDrive()
    private val authorizer = FakeAuthorizer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work = DriveBackupWork(scope)
    private val projects = MutableStateFlow<List<CloudPdfProject>>(emptyList())
    private val confirmed = MutableStateFlow(true)
    private val wifi = MutableStateFlow(true)
    private val models = ViewModelStore()
    private val viewModels = mutableSetOf<DriveBackupViewModel>()
    private val store = FakeProjectStore()
    private var projectsFlow: Flow<List<CloudPdfProject>>? = null
    private var granted = true
    private lateinit var database: FolioDatabase
    private lateinit var repository: PdfRepository
    private lateinit var engine: DriveBackupEngine

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        File(context.filesDir, "pdfs").deleteRecursively()
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        val driveDao = database.driveBackupDao()
        repository = PdfRepository(context, database.pdfDao(), database.syncDao(), driveDao)
        engine = DriveBackupEngine(
            database.pdfDao(), driveDao, prefs, { drive }, { account },
            CloudDocuments(repository, database.pdfDao(), driveDao, prefs, store), RetryBackoff { 0L }
        )
        runBlocking { prefs.clearDriveBackup("alice") }
        val screen = PendingIntent.getActivity(context, 0, Intent("consent"), PendingIntent.FLAG_IMMUTABLE)
        authorizer.before = { if (!granted) throw DrivePermissionException(screen) }
        drive.beforeDownload = {}
    }

    @After
    fun tearDown() {
        val running = viewModels.map { it.viewModelScope.coroutineContext.job } + scope.coroutineContext.job
        models.clear()
        scope.cancel()
        // The main dispatcher must not be taken away under them.
        runBlocking { withTimeout(10_000) { running.joinAll() } }
        database.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(key: String = "vm"): DriveBackupViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DriveBackupViewModel(
                context, account, repository, database.driveBackupDao(), prefs, engine,
                DriveRestorer(context, repository, { drive }, { account }),
                authorizer, work,
                combine(projectsFlow ?: projects, confirmed) { list, sure -> CloudProjectList(list, sure) }, wifi, projectsTimeoutMs = 500
            ) as T
        }
        return ViewModelProvider(models, factory)[key, DriveBackupViewModel::class.java].also { viewModels += it }
    }

    private fun DriveBackupViewModel.await(what: (DriveBackupUiState) -> Boolean): DriveBackupUiState =
        runBlocking { withTimeout(10_000) { state.first { !it.loading && what(it) } } }

    private fun answerConsent(agree: Boolean) = runBlocking {
        withTimeout(10_000) { work.status.first { it.consent != null } }
        assertNotNull(work.takeConsent())
        granted = agree
        work.consentAnswered(agree)
    }

    private fun project(id: String, body: String? = null) = CloudPdfProject(id = id, title = id, editableBody = body)

    @Test
    fun itIsOffAtFirst() {
        val state = viewModel().await { true }
        assertFalse(state.enabled)
        assertNull(state.problem)
        assertFalse(state.everythingBackedUp)
    }

    @Test
    fun switchingOn_asksForPermission_andDecliningLeavesItOff() {
        granted = false
        val vm = viewModel()
        vm.setEnabled(true)
        answerConsent(agree = false)
        val declined = vm.await { it.activity == null && it.message != null }
        assertEquals(DriveMessage.DECLINED, declined.message)
        assertFalse(declined.enabled)

        vm.setEnabled(true)
        answerConsent(agree = true)
        assertNull(vm.await { it.enabled && it.activity == null }.message)

        vm.setEnabled(false)
        vm.await { !it.enabled }
    }

    @Test
    fun agreeingWithoutTheDriveBox_isNoPermission() {
        granted = false
        val vm = viewModel()
        vm.setEnabled(true)
        runBlocking { withTimeout(10_000) { work.status.first { it.consent != null } } }
        work.consentAnswered(true)
        assertEquals(DriveMessage.DECLINED, vm.await { it.message != null }.message)
        assertFalse(vm.state.value.enabled)
    }

    @Test
    fun aQuestionThatWasNeverAnswered_doesNotBlockTheNextTry() {
        granted = false
        val vm = viewModel()
        vm.setEnabled(true)
        runBlocking { withTimeout(10_000) { work.status.first { it.consent != null } } }
        work.takeConsent()
        assertFalse(vm.await { it.waitingForUser }.busy)
        vm.setEnabled(true)
        answerConsent(agree = true)
        vm.await { it.enabled && it.activity == null }
    }

    @Test
    fun theCounts_followTheFilesThemselves() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"), project("p2"))
        for (id in listOf("p1", "p2")) store.projects["alice" to id] = "CREATED"
        val vm = viewModel()
        for (id in listOf("p1", "p2")) {
            drive.put(id, "%PDF1 $id")
            DriveRestorer(context, repository, { drive }, { account }).restore(account, project(id))
        }
        // The document and its row arrive one after the other.
        val done = vm.await { it.total == 2 && it.backedUp == 2 }
        assertEquals(2, done.backedUp)
        assertTrue(done.everythingBackedUp)

        // Its backup is now out of date, so the badge goes.
        val first = repository.localDocumentOf("alice", project("p1"))!!
        val changed = File(context.cacheDir, "changed.pdf").apply { writeText("%PDF2 changed!") }
        repository.replaceDocumentFile(first, changed).getOrThrow()
        val waiting = vm.await { it.waiting == 1 }
        assertFalse(first in waiting.backedUpDocuments)
        assertFalse(waiting.everythingBackedUp)
        engine.runOnce()
        assertNotNull(vm.await { it.waiting == 0 && it.lastBackupAt != null })
        prefs.setDriveProblem("alice", DriveProblem.DRIVE_FULL)
        vm.await { it.problem == DriveProblem.DRIVE_FULL }
        Unit
    }

    @Test
    fun openingAProject_onANewPhone_asksThenRestores_andSwitchesTheBackupOn() {
        granted = false
        drive.put("p1", "%PDF1 exact")
        projects.value = listOf(project("p1"))
        val vm = viewModel()
        vm.openProject(projects.value.single())
        answerConsent(agree = true)
        val state = vm.await { it.enabled && it.activity == null }
        assertNull(state.message)
        val id = work.takeOpenDocument()!!.id
        assertNull(work.takeOpenDocument())
        assertEquals("%PDF1 exact", runBlocking { File(repository.getDocumentById(id)!!.uriString).readText() })
    }

    @Test
    fun aRestore_doesNotUndoTheUsersOwnSwitch() {
        runBlocking { prefs.setDriveBackupEnabled("alice", false) }
        drive.put("p1", "%PDF1 x")
        val vm = viewModel()
        vm.openProject(project("p1"))
        vm.await { it.activity == null && work.status.value.openDocument != null }
        assertFalse(vm.state.value.enabled)
    }

    @Test
    fun aProjectWithoutABackup_isSaidToBeSo_andNothingIsInvented() {
        val vm = viewModel()
        vm.openProject(project("p1"))
        assertEquals(DriveMessage.NEVER_BACKED_UP, vm.await { it.message != null }.message)
        assertTrue(runBlocking { database.pdfDao().getLocalDocuments() }.isEmpty())
    }

    @Test
    fun theNetworkPermissionAndDamage_areNeverCalledMissingBackups() {
        val vm = viewModel()
        drive.put("p1", "%PDF1 x")
        val errors = mapOf(
            offline to DriveMessage.OFFLINE,
            DrivePermissionException() to DriveMessage.RESTORE_NEEDS_PERMISSION,
            DriveChecksumException() to DriveMessage.DAMAGED
        )
        for ((error, message) in errors) {
            drive.beforeDownload = { throw error }
            // Even the text is not used: a newer backup may exist.
            vm.openProject(project("p1", body = "text"))
            vm.await { it.activity == null && it.message == message }
        }
        granted = false
        vm.openProject(project("p1", body = "text"))
        answerConsent(agree = false)
        vm.await { it.activity == null && it.message == DriveMessage.RESTORE_NEEDS_PERMISSION }
        assertTrue(runBlocking { database.pdfDao().getLocalDocuments() }.isEmpty())
    }

    @Test
    fun restoreAll_isOffered_onlyForBackupsThatAreMissingHere_andOutlivesTheScreen() {
        for (id in listOf("p1", "p2")) drive.put(id, "%PDF1 $id")
        projects.value = listOf("p1", "p2", "never").map { project(it) }
        val gate = CompletableDeferred<Unit>()
        drive.beforeDownload = { if (it.name == "p2.pdf") gate.await() }
        val vm = viewModel()
        assertEquals(2, vm.await { it.restorable == 2 }.restorable)

        wifi.value = false
        vm.restoreAll()
        assertEquals(DriveMessage.WIFI_NEEDED, vm.await { it.message != null }.message)
        wifi.value = true
        vm.restoreAll()
        vm.await { it.progress == DriveRestoreProgress(1, 2) }
        models.clear()
        gate.complete(Unit)
        val again = viewModel("again")
        val state = again.await { it.activity == null && it.restorable == 0 }
        assertNull(state.message)
        assertEquals(2, runBlocking { database.pdfDao().getLocalDocuments() }.size)
    }

    @Test
    fun signingOut_endsARestore() = runBlocking {
        drive.put("p1", "%PDF1 x")
        projects.value = listOf(project("p1"))
        val started = CompletableDeferred<Unit>()
        drive.beforeDownload = { started.complete(Unit); awaitCancellation() }
        val vm = viewModel()
        vm.restoreAll()
        started.await()
        work.stop()
        delay(200)
        assertEquals(DriveBackupWork.Status(), work.status.value)
        assertTrue(database.pdfDao().getLocalDocuments().isEmpty())
    }

    private suspend fun addDocument(
        project: String?, text: String = "%PDF1 x", type: String = "IMPORTED", body: String? = null, claimedBy: String? = null
    ): Long {
        val file = File(context.filesDir, "pdfs/${UUID.randomUUID()}.pdf").apply { parentFile!!.mkdirs(); writeText(text) }
        val id = database.pdfDao().insertDocument(
            PdfDocumentEntity(
                title = "t", uriString = file.path, isLocalFile = true, fileSizeBytes = file.length(), pageCount = 1,
                cloudProjectId = project, sourceType = type, editableBody = body
            )
        )
        if (claimedBy != null) database.driveBackupDao().claim(claimedBy, project!!, id)
        return id
    }

    @Test
    fun everyDocumentCounts_withoutARowOrAProjectToo() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"), project("p2"))
        val done = addDocument("p1", claimedBy = "alice")
        engine.runOnce()
        val vm = viewModel()
        vm.await { it.total == 1 && it.everythingBackedUp }

        addDocument("p2") // Linked by an older version, and not looked at yet.
        addDocument(null) // Never linked, or refused by Firestore.
        val state = vm.await { it.total == 3 }
        assertEquals(setOf(done), state.backedUpDocuments)
        assertEquals(2, state.waiting)
        assertFalse(state.everythingBackedUp)

        addDocument("p9", claimedBy = "bob") // Another user's.
        addDocument(null)
        assertEquals(4, vm.await { it.total >= 4 }.total)
    }

    @Test
    fun documentsOutsideTheAccount_haveTheirOwnLine_andPreventSynced() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"))
        addDocument("p1", claimedBy = "alice")
        engine.runOnce()
        val vm = viewModel()
        vm.await { it.everythingBackedUp }
        addDocument("p8") // Its project no longer exists.
        val state = vm.await { it.notLinked == 1 }
        assertEquals(0, state.waiting)
        assertFalse(state.everythingBackedUp)

        // One that is known to be another user's is none of this user's business.
        val bobs = addDocument(null)
        database.driveBackupDao().upsert(
            DriveBackupEntity("bob", unlinkedKey(bobs), bobs, null, null, null, null, BackupState.UNLINKED)
        )
        val last = addDocument(null)
        assertTrue(last > bobs)
        assertEquals(1, vm.await { it.total == 3 && it.foreign > 0 }.foreign)
    }

    @Test
    fun documentsOfAnotherAccount_countApart_andPreventSynced() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"))
        addDocument("p1", claimedBy = "alice")
        engine.runOnce()
        val vm = viewModel()
        vm.await { it.everythingBackedUp }
        addDocument("p2", claimedBy = "bob")
        val state = vm.await { it.foreign == 1 }
        assertEquals(1, state.total)
        assertEquals(1, state.backedUp)
        assertFalse(state.everythingBackedUp)
    }

    @Test
    fun aBackupWhoseProjectIsGone_isNotCalledSafe() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        store.projects["alice" to "p1"] = "IMPORTED"
        projects.value = listOf(project("p1"))
        val id = addDocument("p1", claimedBy = "alice")
        engine.runOnce()
        val vm = viewModel()
        vm.await { id in it.backedUpDocuments }

        // From the cache, or with Firestore not agreeing: that proves nothing.
        confirmed.value = false
        projects.value = emptyList()
        delay(300)
        assertEquals(setOf(id), vm.state.value.backedUpDocuments)
        assertEquals(BackupState.DONE, database.driveBackupDao().find("alice", "p1")!!.state)

        // Deleted on another phone, while its file is still in Drive.
        store.projects.clear()
        confirmed.value = true
        val state = vm.await { it.gone == 1 }
        assertTrue(state.backedUpDocuments.isEmpty())
        assertEquals(0, state.waiting)
        assertFalse(state.everythingBackedUp)
        withTimeout(10_000) {
            while (database.driveBackupDao().find("alice", "p1")!!.state != BackupState.GONE) delay(20)
        }
        assertEquals("%PDF1 x", drive.text("p1"))
    }

    @Test
    fun aDocumentThatIsNotInTheListYet_isNotCalledDeleted() = runBlocking {
        // Just linked: the list is a moment behind.
        store.projects["alice" to "p1"] = "IMPORTED"
        addDocument("p1", claimedBy = "alice")
        val vm = viewModel()
        assertEquals(1, vm.await { it.total == 1 }.waiting)
        delay(300)
        assertEquals(BackupState.PENDING, database.driveBackupDao().find("alice", "p1")!!.state)
        // Older documents of the app that no list has confirmed are not judged either.
        confirmed.value = false
        addDocument("p8")
        assertEquals(0, vm.await { it.total == 2 }.notLinked)
    }

    @Test
    fun aConflict_isNamed_andDeletingTheCopyOffersTheVersionFromDrive() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"))
        store.projects["alice" to "p1"] = "IMPORTED"
        val id = addDocument("p1", claimedBy = "alice")
        engine.runOnce()
        drive.files.clear()
        drive.put("p1", "%PDF2 newer")
        engine.runOnce()
        val vm = viewModel()
        assertEquals(listOf("t"), vm.await { it.conflicts == 1 }.conflictTitles)

        CloudDocuments(repository, database.pdfDao(), database.driveBackupDao(), prefs, store)
            .deleteDocument("alice", repository.getDocumentById(id)!!)
        vm.await { it.notOnPhone == 1 && it.restorable == 1 && it.conflicts == 0 }
        vm.openProject(project("p1"))
        vm.await { it.activity == null && it.notOnPhone == 0 }
        assertEquals("%PDF2 newer", File(work.takeOpenDocument()!!.uriString).readText())
    }

    @Test
    fun aProjectThatIsBeingDeleted_isNotOfferedForRestore() = runBlocking {
        drive.put("p1", "%PDF1 x")
        projects.value = listOf(project("p1"), project("p2"))
        for (state in listOf(BackupState.DELETE, BackupState.DELETE_DOCUMENT)) {
            database.driveBackupDao().queueDeletion("alice", "p1", state)
            val vm = viewModel(state.name)
            assertEquals(setOf("p1"), vm.await { it.notOnPhone == 1 }.deleting)
            vm.restoreAll()
            assertEquals(DriveMessage.NOTHING_TO_RESTORE, vm.await { it.activity == null && it.message != null }.message)
            work.show(null)
        }
        assertTrue(database.pdfDao().getLocalDocuments().isEmpty())
    }

    @Test
    fun aScansTextRewrittenOffline_isCounted_andTheScanIsStillMissing() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1").copy(sourceType = "SCANNED"))
        val id = addDocument("p1", type = "CREATED", body = "my text")
        database.driveBackupDao().upsert(
            DriveBackupEntity("alice", unlinkedKey(id), id, null, null, null, null, BackupState.UNLINKED)
        )
        val state = viewModel().await { it.total == 1 && it.notOnPhone == 1 }
        assertEquals(1, state.waiting)
        assertFalse(state.everythingBackedUp)
    }

    @Test
    fun onlyConfirmedVersions_areBackedUp() = runBlocking {
        prefs.setDriveBackupEnabled("alice", true)
        projects.value = listOf(project("p1"), project("p2"))
        addDocument("p1", "%PDF1 one", claimedBy = "alice")
        addDocument("p2", "%PDF1 two", claimedBy = "alice")
        store.projects["alice" to "p2"] = "IMPORTED"
        engine.runOnce()
        val vm = viewModel()
        vm.await { it.backedUp == 2 }
        drive.files.clear()
        drive.put("p1", "%PDF1 from another phone")
        store.projects.remove("alice" to "p2")
        engine.runOnce()
        val state = vm.await { it.conflicts == 1 && it.gone == 1 }
        assertEquals(0, state.backedUp)
        assertEquals(0, state.waiting)
        assertFalse(state.everythingBackedUp)
    }

    @Test
    fun madeUpPdfs_countAsNotOnThisPhone() = runBlocking {
        granted = false
        projects.value = listOf(project("p1").copy(sourceType = "SCANNED"), project("p2"))
        addDocument("p1", type = "CREATED", body = "OCR text")
        val vm = viewModel()
        val state = vm.await { it.notOnPhone == 2 }
        assertEquals(0, state.total)
        assertFalse(state.enabled)
    }

    @Test
    fun onANewPhone_missingDocumentsAreOffered_andTheButtonAsksAndRestores() {
        // The view model looks for backups by itself, and is not let in.
        drive.down = DrivePermissionException()
        granted = false
        drive.put("p1", "%PDF1 one")
        projects.value = listOf(project("p1"), project("never"))
        val vm = viewModel()
        val before = vm.await { it.notOnPhone == 2 }
        assertFalse(before.backupsKnown)
        assertFalse(before.enabled)
        vm.restoreAll()
        drive.down = null
        answerConsent(agree = true)
        val after = vm.await { it.activity == null && it.notOnPhone == 1 && it.backupsKnown }
        assertEquals(0, after.restorable)
        assertTrue(after.enabled)
        assertNull(after.message)

        vm.restoreAll()
        assertEquals(DriveMessage.NOTHING_TO_RESTORE, vm.await { it.activity == null && it.message != null }.message)
    }

    @Test
    fun projectsThatNeverLoad_endAsOffline() {
        projectsFlow = MutableSharedFlow()
        val vm = viewModel()
        vm.restoreAll()
        assertEquals(DriveMessage.OFFLINE, vm.await { it.activity == null && it.message != null }.message)
    }

    @Test
    fun aMissingAccount_isSaid_forBackupAndForRestore() {
        authorizer.before = { throw DriveAccountMissingException() }
        val vm = viewModel()
        vm.setEnabled(true)
        assertEquals(DriveMessage.ACCOUNT_MISSING, vm.await { it.activity == null && it.message != null }.message)
        assertFalse(vm.state.value.enabled)
        vm.openProject(project("p1"))
        vm.await { it.message == DriveMessage.RESTORE_ACCOUNT_MISSING }
        vm.restoreAll()
        vm.await { it.activity == null && it.message == DriveMessage.RESTORE_ACCOUNT_MISSING }
    }

    @Test
    fun aMessage_staysUntilItWasAnnounced_andTheUserMovesOn() {
        authorizer.before = { throw DriveAccountMissingException() }
        val vm = viewModel()
        vm.setEnabled(true)
        assertFalse(vm.await { it.message != null }.messageAnnounced)
        work.messageAnnounced()
        assertNotNull(vm.await { it.messageAnnounced }.message)
        vm.setEnabled(true)
        assertFalse(vm.await { it.activity == null && it.message != null && !it.messageAnnounced }.messageAnnounced)
        vm.messageSeen()
        vm.await { it.message == null }
    }

    @Test
    fun openingAProject_namesIt_andHandsOverItsLock() {
        val hash = PdfSecurityAndToolsEngine.hashPassword("secret")
        drive.put("p1", "%PDF1 x", lockHash = hash)
        val gate = CompletableDeferred<Unit>()
        drive.beforeDownload = { gate.await() }
        val vm = viewModel()
        vm.openProject(project("p1"))
        assertTrue(vm.await { it.openingProject == "p1" }.busy)
        gate.complete(Unit)
        assertNull(vm.await { it.activity == null }.openingProject)
        assertEquals(hash, work.takeOpenDocument()!!.takeIf { it.isLocked }?.lockHash)
    }
}

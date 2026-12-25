package com.example.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudPdfProject
import com.example.cloud.FakeProjectStore
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfRepository
import com.example.drive.DriveAccount
import com.example.drive.DriveBackupEngine
import com.example.drive.DriveChecksumException
import com.example.drive.DrivePermissionException
import com.example.drive.DriveProblem
import com.example.drive.DriveRestorer
import com.example.drive.FakeAuthorizer
import com.example.drive.FakeDrive
import com.example.drive.offline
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
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val wifi = MutableStateFlow(true)
    private val models = ViewModelStore()
    private val store = FakeProjectStore()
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
        models.clear()
        scope.cancel()
        database.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(key: String = "vm"): DriveBackupViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DriveBackupViewModel(
                context, account, repository, database.driveBackupDao(), prefs, engine,
                DriveRestorer(context, repository, { drive }, { account }),
                authorizer, work, projects, wifi
            ) as T
        }
        return ViewModelProvider(models, factory)[key, DriveBackupViewModel::class.java]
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
        val vm = viewModel()
        for (id in listOf("p1", "p2")) {
            drive.put(id, "%PDF1 $id")
            DriveRestorer(context, repository, { drive }, { account }).restore(account, project(id))
        }
        val done = vm.await { it.total == 2 }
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
        val id = work.takeOpenDocument()!!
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
}

package com.example.ui

import android.content.Context
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.sync.FakePc
import com.example.sync.PairingPayload
import com.example.sync.PcEndpoint
import com.example.sync.PcProbe
import com.example.sync.noNetwork
import com.example.sync.PcStatus
import com.example.sync.PcSyncContent
import com.example.sync.PcSyncEngine
import com.example.sync.RetryBackoff
import com.example.sync.ShadowOpenNetwork
import com.example.sync.SyncItemEntity
import com.example.sync.TestHttpsServer
import com.example.sync.UploadResult
import com.example.sync.addNetwork
import com.example.sync.addWifiNetwork
import com.example.sync.reply
import com.google.mlkit.common.MlKitException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowOpenNetwork::class])
class PcLinkViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val pc = FakePc()
    private var found: PcEndpoint? = PcEndpoint("192.168.1.5", 53317)
    private var onFind: suspend () -> Unit = {}
    private var finds = 0
    private var clock = 0L
    private var probed = PcProbe.PAIRED
    private val probes = mutableListOf<PcEndpoint>()
    private var onProbe: suspend () -> Unit = {}
    private val link = PcLink("Desk", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work = PcLinkWork(scope)
    private val store = ViewModelStore()

    private lateinit var database: FolioDatabase
    private lateinit var engine: PcSyncEngine

    private val syncDao get() = database.syncDao()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        val dao = database.pdfDao()
        val repository = PdfRepository(context, dao, syncDao, database.driveBackupDao())
        engine = PcSyncEngine(
            context, repository, dao, syncDao, prefs,
            clientFactory = { _, _ -> pc },
            findEndpoint = { _, _ -> finds++; onFind(); found },
            content = PcSyncContent(context, repository, dao) { _, _, _ -> null },
            backoff = RetryBackoff { 0L },
            uploadBackoff = RetryBackoff { 0L },
            outOfMemory = mutableSetOf(),
            background = CoroutineScope(Dispatchers.Unconfined),
            probe = { _, endpoint, _ -> probes.add(endpoint); onProbe(); probed }
        )
        runBlocking { prefs.setPcLink(null) }
        addWifiNetwork(context)
    }

    @After
    fun tearDown() {
        store.clear()
        scope.cancel()
        runBlocking { prefs.setPcLink(null) }
        database.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(key: String = "vm"): PcLinkViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PcLinkViewModel(context, engine, prefs, syncDao, work) { clock } as T
        }
        return ViewModelProvider(store, factory)[key, PcLinkViewModel::class.java]
    }

    private fun linked(with: PcLink = link) = runBlocking { prefs.setPcLink(with) }

    private fun PcLinkViewModel.await(what: (PcLinkUiState) -> Boolean): PcLinkUiState =
        runBlocking { withTimeout(10_000) { state.first { !it.loading && what(it) } } }

    private fun addDocument(title: String) = runBlocking {
        val file = File(folder.root, "$title.pdf").apply { writeText("%PDF1 $title") }
        database.pdfDao().insertDocument(
            PdfDocumentEntity(title = title, uriString = file.absolutePath, isLocalFile = true, fileSizeBytes = file.length(), pageCount = 1)
        )
    }

    @Test
    fun withoutAPc_itIsNotLinked() {
        val state = viewModel().await { true }
        assertEquals(PcLinkUiState(), state)
    }

    @Test
    fun aCodeThatIsNotFromThePc_isSaidToBeSo() {
        val vm = viewModel()
        vm.onScanned("https://example.com")
        vm.await { it.message == PcLinkMessage.INVALID_CODE }
        vm.onScanned(null)
        vm.await { it.message == PcLinkMessage.INVALID_CODE && !it.linked }
    }

    @Test
    fun aCancelledScanIsSilent_andAScannerThatCannotStartIsNot() {
        val vm = viewModel()
        assertFalse(vm.onScanFailed(MlKitException("cancelled", MlKitException.CODE_SCANNER_CANCELLED)))
        assertNull(work.status.value.message)
        assertNull(vm.await { true }.message)
        assertTrue(vm.onScanFailed(MlKitException("downloading", MlKitException.UNAVAILABLE)))
        vm.await { it.message == PcLinkMessage.SCANNER_UNAVAILABLE }
    }

    @Test
    fun openingTheScreen_checksThePc() {
        linked()
        val vm = viewModel()
        assertNull(vm.await { it.linked }.reachable)
        vm.refreshStatus()
        vm.await { it.reachable == true }
        found = null
        clock += 5_000
        vm.refreshStatus()
        vm.await { it.reachable == false }
        found = PcEndpoint("192.168.1.5", 53317)
        pc.status = PcStatus.UNAUTHORIZED
        clock += 5_000
        vm.refreshStatus()
        vm.await { it.revoked }
    }

    @Test
    fun comingBackToTheScreen_checksAtMostEveryFewSeconds() {
        linked()
        val vm = viewModel()
        vm.await { it.linked }
        vm.refreshStatus()
        vm.await { it.reachable == true }
        clock += 4_999
        vm.refreshStatus()
        assertEquals(1, finds)
        found = null
        clock += 1
        vm.refreshStatus()
        vm.await { it.reachable == false }
        assertEquals(2, finds)
    }

    @Test
    fun aRefusedCode_saysItExpired() {
        TestHttpsServer().use { server ->
            server.handler = { exchange, _ -> exchange.reply(403) }
            val vm = viewModel()
            // A scanned code cannot name this computer itself, so it is handed over already read.
            vm.pair(PairingPayload("Desk", listOf("127.0.0.1"), server.port, server.fingerprint, "used"))
            vm.await { !it.busy && it.message == PcLinkMessage.CODE_EXPIRED && !it.linked }
        }
    }

    @Test
    fun switchedOff_syncNowAndSendPreviousStillWork() {
        linked(link.copy(enabled = false))
        addDocument("A")
        val vm = viewModel()
        vm.syncNow()
        vm.await { !it.busy && it.reachable == true && it.lastSyncAt != null && !it.enabled }
        assertEquals(1, pc.uploads.size)
        vm.sendPrevious()
        runBlocking { withTimeout(10_000) { while (pc.uploads.size < 2) delay(10) } }
    }

    @Test
    fun sendingPrevious_showsItsProgress_andSoDoesAManualSyncOfSeveral() {
        linked()
        addDocument("A")
        val release = CompletableDeferred<Unit>()
        pc.answer = { release.await(); UploadResult.SAVED }
        val vm = viewModel()
        vm.sendPrevious()
        vm.await { it.progress == PcLinkProgress(0, 1) }
        release.complete(Unit)
        vm.await { !it.busy && it.progress == null }

        // One item alone needs no bar on a manual sync.
        val second = CompletableDeferred<Unit>()
        pc.answer = { second.await(); UploadResult.SAVED }
        addDocument("B")
        vm.syncNow()
        runBlocking { withTimeout(10_000) { while (pc.uploads.size < 2) delay(10) } }
        assertNull(work.status.value.progress)
        second.complete(Unit)
        vm.await { !it.busy }

        val third = CompletableDeferred<Unit>()
        pc.answer = { if (it.title == "D") third.await(); UploadResult.SAVED }
        addDocument("C")
        addDocument("D")
        vm.syncNow()
        vm.await { it.progress == PcLinkProgress(1, 2) }
        third.complete(Unit)
        vm.await { !it.busy && it.progress == null }
    }

    @Test
    fun onceEverythingIsSent_theBarGivesWayToTheDownloads() {
        linked()
        addDocument("A")
        addDocument("B")
        pc.put("f1", "Long.pdf", "%PDF1 long")
        val downloading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        pc.beforeDownload = { downloading.complete(Unit); release.await(); false }
        val vm = viewModel()
        vm.syncNow()
        runBlocking { withTimeout(10_000) { downloading.await() } }
        assertEquals(2, pc.uploads.size)
        assertNull(work.status.value.progress)
        assertEquals(PcLinkActivity.SYNCING, work.status.value.activity)
        release.complete(Unit)
        vm.await { !it.busy }
    }

    @Test
    fun aPcThatIsGoneByTheTimeThePassEnds_isNotReportedUnreachable() {
        linked()
        found = null
        onFind = { prefs.setPcLink(null) }
        val vm = viewModel()
        vm.syncNow()
        vm.await { !it.busy && !it.linked }
        assertNull(work.status.value.message)
    }

    @Test
    fun aFailureAfterTheScreenWasLeft_isNotShownLater() {
        linked()
        found = null
        val release = CompletableDeferred<Unit>()
        onFind = { release.await() }
        val vm = viewModel()
        vm.syncNow()
        vm.await { it.busy }
        store.clear()
        release.complete(Unit)
        runBlocking { withTimeout(10_000) { work.status.first { it.activity == null } } }
        assertNull(viewModel("again").await { it.linked }.message)
    }

    @Test
    fun aLockDuringAScan_bringsTheUserBackToTheScreenOnce() {
        work.appLocked() // No scanner was open.
        assertFalse(work.takeReturn())

        work.scanStarted()
        work.scanEnded()
        work.appLocked()
        assertFalse(work.takeReturn())

        work.scanStarted()
        work.appLocked() // The scanner covered the app.
        work.scanEnded()
        assertTrue(work.takeReturn())
        assertFalse(work.takeReturn())
    }

    @Test
    fun syncNow_reportsWhatItFound() {
        linked()
        addDocument("A")
        val vm = viewModel()
        vm.syncNow()
        // The counts come from the database, a moment after the rest.
        val done = vm.await { !it.busy && it.reachable == true && it.lastSyncAt != null && it.pending == 0 }
        assertEquals("Desk", done.pcName)
        assertNull(done.message)
        assertEquals(1, pc.uploads.size)

        found = null
        addDocument("B")
        vm.syncNow()
        val away = vm.await { !it.busy && it.message == PcLinkMessage.FAILED && it.pending == 1 }
        assertEquals(false, away.reachable)
    }

    @Test
    fun withoutWifi_syncingAndLinkingSayThatItIsNeeded() {
        addNetwork(context, NetworkCapabilities.TRANSPORT_CELLULAR)
        found = null
        linked()
        val vm = viewModel()
        vm.syncNow()
        vm.await { !it.busy && it.message == PcLinkMessage.WIFI_NEEDED && it.reachable == false }

        TestHttpsServer().use { server ->
            vm.pair(PairingPayload("Desk", listOf("127.0.0.1"), server.port, server.fingerprint, "code"))
            vm.await { !it.busy && it.message == PcLinkMessage.WIFI_NEEDED }
            assertTrue(server.requests.isEmpty())
        }

        // Back on Wi-Fi the message goes away by itself.
        addWifiNetwork(context)
        found = PcEndpoint("192.168.1.5", 53317)
        vm.refreshStatus()
        vm.await { it.reachable == true && it.message == null }
    }

    @Test
    fun whileItRuns_itIsBusy_startsNothingElse_andSurvivesTheScreen() {
        linked()
        addDocument("A")
        val release = CompletableDeferred<Unit>()
        pc.answer = { release.await(); UploadResult.SAVED }
        val vm = viewModel()
        vm.syncNow()
        vm.await { it.activity == PcLinkActivity.SYNCING }
        vm.unlink()
        vm.syncNow()
        store.clear() // The screen is left.

        val again = viewModel("again")
        again.await { it.activity == PcLinkActivity.SYNCING && it.linked }
        release.complete(Unit)
        again.await { !it.busy && it.lastSyncAt != null }
        assertEquals(1, pc.uploads.size)
        assertEquals(0, pc.unpaired)
    }

    @Test
    fun aRemovedLink_isShownAsRevoked() {
        linked()
        addDocument("A")
        pc.status = PcStatus.UNAUTHORIZED
        pc.answer = { UploadResult.UNAUTHORIZED }
        val vm = viewModel()
        vm.syncNow()
        vm.await { !it.busy && it.revoked }
    }

    @Test
    fun switchingSyncOff_keepsTheLink_andIsNotRevoked() {
        linked()
        val vm = viewModel()
        vm.setEnabled(false)
        val off = vm.await { it.linked && !it.enabled }
        assertEquals(false, off.revoked)
        vm.setEnabled(true)
        vm.await { it.enabled }
    }

    @Test
    fun sendingPreviousFiles_queuesAndSendsThem() {
        linked()
        addDocument("Old")
        runBlocking {
            syncDao.upsert(SyncItemEntity(kind = "PDF", localKey = "1", fingerprint = "x", sentSha256 = null, state = "BASELINE"))
        }
        val vm = viewModel()
        vm.sendPrevious()
        vm.await { !it.busy && it.lastSyncAt != null }
        assertEquals(listOf("Old"), pc.uploads.map { it.title })
    }

    @Test
    fun unlinking_forgetsThePc() {
        linked()
        val vm = viewModel()
        vm.unlink()
        val state = vm.await { !it.busy && !it.linked }
        assertNull(state.pcName)
        assertEquals(1, pc.unpaired)
    }

    @Test
    fun skippedItems_areCounted() {
        linked()
        runBlocking {
            syncDao.upsert(SyncItemEntity(kind = "PDF", localKey = "1", fingerprint = "x", sentSha256 = null, state = "SKIPPED"))
        }
        viewModel().await { it.skipped == 1 }
    }

    @Test
    fun aTypedAddressThatAnswers_isSaved_saidSo_andSyncs() {
        linked()
        addDocument("A")
        val vm = viewModel()
        vm.connect("١٩٢.١٦٨.١.٩:٥٣٣٢٠")
        val done = vm.await { !it.busy && it.message == PcLinkMessage.ADDRESS_SAVED && it.reachable == true && it.lastSyncAt != null }
        assertNull(done.progress)
        assertEquals(listOf(PcEndpoint("192.168.1.9", 53320)), probes)
        assertEquals("192.168.1.9", runBlocking { prefs.pcLinkFlow.first() }!!.lastHost)
        assertEquals(1, pc.uploads.size)
    }

    @Test
    fun aTypedAddressThatFails_saysWhy_andChangesNothing() {
        linked()
        val vm = viewModel()
        vm.connect("desk.local")
        vm.await { it.message == PcLinkMessage.ADDRESS_INVALID }
        assertTrue(probes.isEmpty())

        probed = PcProbe.OTHER_DEVICE
        vm.connect("192.168.1.9:53317")
        vm.await { !it.busy && it.message == PcLinkMessage.ADDRESS_OTHER_DEVICE }
        probed = PcProbe.NO_ANSWER
        vm.connect("192.168.1.9:53317")
        vm.await { !it.busy && it.message == PcLinkMessage.ADDRESS_NO_ANSWER }
        noNetwork(context)
        vm.connect("192.168.1.9:53317")
        vm.await { !it.busy && it.message == PcLinkMessage.WIFI_NEEDED }
        assertEquals(link, runBlocking { prefs.pcLinkFlow.first() })
    }

    @Test
    fun whileTryingAnAddress_itSaysConnecting() {
        linked()
        val vm = viewModel()
        val release = CompletableDeferred<Unit>()
        onProbe = { release.await() }
        vm.connect("192.168.1.9")
        vm.await { it.activity == PcLinkActivity.CONNECTING }
        release.complete(Unit)
        vm.await { !it.busy }
    }

    @Test
    fun aSearchForTheOldAddressThatEndsLate_doesNotUndoAConnection() {
        linked()
        found = null
        val release = CompletableDeferred<Unit>()
        onFind = { if (finds == 1) release.await() }
        pc.status = PcStatus.OK
        val vm = viewModel()
        vm.await { it.linked }
        vm.refreshStatus()
        runBlocking { withTimeout(10_000) { while (finds < 1) delay(10) } }
        found = PcEndpoint("192.168.1.9", 53317)
        vm.connect("192.168.1.9:53317")
        vm.await { !it.busy && it.reachable == true }
        found = null
        release.complete(Unit)
        runBlocking { delay(300) }
        assertEquals(true, vm.await { true }.reachable)
    }

    @Test
    fun deviceName_isTheUsersName_elseTheModel() {
        assertEquals("Acme Phone 3", pcLinkDeviceName(context, "Acme", "Phone 3"))
        assertEquals("ACME Phone 3", pcLinkDeviceName(context, "acme", "ACME Phone 3"))
        Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, "  Sara's phone ")
        assertEquals("Sara's phone", pcLinkDeviceName(context, "Acme", "Phone 3"))
        Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, "n".repeat(63) + "😀 tail")
        val long = pcLinkDeviceName(context, "Acme", "Phone 3")
        assertEquals("n".repeat(63), long)
    }
}

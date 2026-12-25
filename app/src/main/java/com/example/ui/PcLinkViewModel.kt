package com.example.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.sync.AddressResult
import com.example.sync.PairResult
import com.example.sync.PairingPayload
import com.example.sync.PcAddress
import com.example.sync.PcStatus
import com.example.sync.PcSyncEngine
import com.example.sync.PcSyncScheduler
import com.example.sync.SyncDao
import com.example.sync.lanNetwork
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is being done for the screen. */
enum class PcLinkActivity { LINKING, SYNCING, UNLINKING, CONNECTING }

/** Something to tell the user. The screen puts it into words. */
enum class PcLinkMessage {
    INVALID_CODE, CODE_EXPIRED, FAILED, WIFI_NEEDED, SCANNER_UNAVAILABLE,
    ADDRESS_INVALID, ADDRESS_OTHER_DEVICE, ADDRESS_NO_ANSWER, ADDRESS_SAVED;

    /** About the address the user typed. */
    val aboutAddress: Boolean
        get() = this == ADDRESS_INVALID || this == ADDRESS_OTHER_DEVICE ||
            this == ADDRESS_NO_ANSWER || this == ADDRESS_SAVED
}

/** How far the sending is. */
data class PcLinkProgress(val sent: Int, val total: Int)

data class PcLinkUiState(
    /** Nothing has been read yet. */
    val loading: Boolean = false,
    val linked: Boolean = false,
    val pcName: String? = null,
    /** Null until the PC has been looked for. */
    val reachable: Boolean? = null,
    val lastSyncAt: Long? = null,
    val pending: Int = 0,
    val skipped: Int = 0,
    /** The user's switch for automatic sync. */
    val enabled: Boolean = false,
    /** The PC removed this phone. */
    val revoked: Boolean = false,
    val activity: PcLinkActivity? = null,
    val message: PcLinkMessage? = null,
    val progress: PcLinkProgress? = null
) {
    val busy: Boolean get() = activity != null
}

/** What outlives the screen: the work in progress and what it found. */
class PcLinkWork(val scope: CoroutineScope) {
    data class Status(
        val activity: PcLinkActivity? = null,
        /** The pairing, by its time, that [reachable] is about. */
        val checkedPairing: Long? = null,
        val reachable: Boolean? = null,
        val message: PcLinkMessage? = null,
        val progress: PcLinkProgress? = null,
        /** False once the user has left the screen: a message then would be stale on the next visit. */
        val watched: Boolean = true
    )

    val status = MutableStateFlow(Status())

    fun show(message: PcLinkMessage?) = status.update { if (it.watched) it.copy(message = message) else it }

    fun entered() = status.update { it.copy(watched = true) }

    fun left() = status.update { it.copy(watched = false, message = null) }

    fun sending(sent: Int, total: Int) = status.update { it.copy(progress = PcLinkProgress(sent, total)) }

    /** Downloads may still follow, and the bar is not about those. */
    fun allSent() = status.update { it.copy(progress = null) }

    fun reached(link: PcLink, reachable: Boolean?) =
        status.update { it.copy(checkedPairing = link.pairedAt, reachable = reachable) }

    // For the app lock, which closes when the scanner covers the app. All on the main thread.
    private var scanning = false
    private var returnAfterUnlock = false

    fun scanStarted() {
        scanning = true
    }

    fun scanEnded() {
        scanning = false
    }

    fun appLocked() {
        if (scanning) returnAfterUnlock = true
    }

    /** True once, if the lock closed on a scan and the screen it was started from should be shown again. */
    fun takeReturn(): Boolean = returnAfterUnlock.also { returnAfterUnlock = false }

    /** Runs [work] unless something else is in progress. */
    fun run(activity: PcLinkActivity, work: suspend () -> Unit) {
        val before = status.getAndUpdate {
            if (it.activity == null) it.copy(activity = activity, message = null) else it
        }
        if (before.activity != null) return
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The message could name a document.
                Log.w("PcLinkWork", "Failed: ${e.javaClass.simpleName}")
                show(PcLinkMessage.FAILED)
            } finally {
                status.update { it.copy(activity = null, progress = null) }
            }
        }
    }

    companion object {
        /** The one of the app, so that leaving the screen stops nothing. */
        val shared = PcLinkWork(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}

/** The "link to computer" screen. */
class PcLinkViewModel internal constructor(
    private val app: Context,
    private val engine: PcSyncEngine,
    private val prefs: AppPreferencesRepository,
    syncDao: SyncDao,
    private val work: PcLinkWork,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime
) : ViewModel() {

    private var checkedAt: Long? = null

    val state: StateFlow<PcLinkUiState> = combine(
        prefs.pcLinkFlow,
        prefs.pcLastSyncFlow,
        syncDao.pendingCountFlow(),
        syncDao.skippedCountFlow(),
        work.status
    ) { link, lastSync, pending, skipped, status ->
        PcLinkUiState(
            linked = link != null,
            pcName = link?.pcName,
            reachable = status.reachable.takeIf { link != null && status.checkedPairing == link.pairedAt },
            lastSyncAt = lastSync,
            pending = if (link == null) 0 else pending,
            skipped = if (link == null) 0 else skipped,
            enabled = link?.enabled == true,
            revoked = link?.revoked == true,
            activity = status.activity,
            message = status.message,
            progress = status.progress
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PcLinkUiState(loading = true))

    init {
        work.entered()
        // A background pass that gets through while the screen is open.
        viewModelScope.launch {
            prefs.pcLastSyncFlow.drop(1).collect { at ->
                val link = prefs.pcLinkFlow.first()
                if (at != null && link != null) work.reached(link, true)
            }
        }
    }

    /** Looks for the PC, when the screen opens or comes back, but not over and over. */
    fun refreshStatus() {
        val now = elapsed()
        viewModelScope.launch {
            val link = prefs.pcLinkFlow.first()
            // Work in progress finds out by itself.
            if (link == null || link.revoked || work.status.value.activity != null) return@launch
            val last = checkedAt
            if (last != null && now - last < RECHECK_AFTER_MS) return@launch
            checkedAt = now
            // What an earlier visit found is not shown as if it were current.
            if (last == null) work.reached(link, null)
            try {
                val status = engine.checkPc() ?: return@launch
                // A search that began before the user connected to another address says nothing about it.
                val current = prefs.pcLinkFlow.first()
                if (status == PcStatus.UNREACHABLE && current != null &&
                    (current.lastHost != link.lastHost || current.port != link.port)
                ) return@launch
                work.reached(link, status != PcStatus.UNREACHABLE)
                if (status == PcStatus.OK) {
                    val outdated = setOf(PcLinkMessage.FAILED, PcLinkMessage.WIFI_NEEDED)
                    work.status.update { if (it.message in outdated) it.copy(message = null) else it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Status not checked: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Opens Google's code scanner and pairs with what it reads. Closing it does nothing. */
    fun scanAndPair(activity: Activity) {
        if (work.status.value.activity != null) return
        work.show(null)
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        val scanner = GmsBarcodeScanning.getClient(activity, options)
        work.scanStarted()
        scanner.startScan()
            .addOnCompleteListener { work.scanEnded() }
            .addOnSuccessListener { onScanned(it.rawValue) }
            .addOnFailureListener { e ->
                if (onScanFailed(e)) {
                    // Play services may still have to download the scanner: ask, for the next try.
                    ModuleInstall.getClient(app)
                        .installModules(ModuleInstallRequest.newBuilder().addApi(scanner).build())
                }
            }
    }

    /** False if the user just closed the scanner. */
    internal fun onScanFailed(error: Exception): Boolean {
        if (error is MlKitException && error.errorCode == MlKitException.CODE_SCANNER_CANCELLED) return false
        Log.w(TAG, "Scanner failed: ${error.javaClass.simpleName}")
        work.show(PcLinkMessage.SCANNER_UNAVAILABLE)
        return true
    }

    internal fun onScanned(text: String?) {
        val payload = text?.let(PairingPayload::parse) ?: return work.show(PcLinkMessage.INVALID_CODE)
        pair(payload)
    }

    internal fun pair(payload: PairingPayload) {
        work.run(PcLinkActivity.LINKING) {
            when (engine.pairWith(payload, pcLinkDeviceName(app))) {
                PairResult.PAIRED -> sync(manual = false)
                PairResult.CODE_REFUSED -> work.show(PcLinkMessage.CODE_EXPIRED)
                PairResult.UNREACHABLE -> work.show(notReached())
            }
        }
    }

    /** Tries the address of the PC that the user typed, and syncs if it is the paired one. */
    fun connect(text: String) {
        if (work.status.value.activity != null) return
        val address = PcAddress.parse(text) ?: return work.show(PcLinkMessage.ADDRESS_INVALID)
        work.run(PcLinkActivity.CONNECTING) {
            val link = prefs.pcLinkFlow.first() ?: return@run
            when (engine.useAddress(address)) {
                AddressResult.SAVED -> {
                    work.reached(link, true)
                    work.show(PcLinkMessage.ADDRESS_SAVED)
                    sync(manual = false)
                }
                // The screen shows that the link was removed.
                AddressResult.REVOKED -> Unit
                AddressResult.OTHER_DEVICE -> work.show(PcLinkMessage.ADDRESS_OTHER_DEVICE)
                AddressResult.NO_ANSWER -> work.show(PcLinkMessage.ADDRESS_NO_ANSWER)
                AddressResult.NO_WIFI -> work.show(PcLinkMessage.WIFI_NEEDED)
            }
        }
    }

    /** Calls the engine itself: WorkManager may never run on a Wi-Fi network without internet. */
    fun syncNow() = work.run(PcLinkActivity.SYNCING) { sync(manual = true, barFrom = 2) }

    fun setEnabled(enabled: Boolean) {
        work.scope.launch {
            prefs.setPcSyncEnabled(enabled)
            if (enabled) {
                PcSyncScheduler.ensurePeriodic(app)
                PcSyncScheduler.requestSoon(app)
            } else {
                PcSyncScheduler.cancelAll(app)
            }
        }
    }

    fun sendPrevious() = work.run(PcLinkActivity.SYNCING) {
        engine.queueAllExisting()
        sync(manual = true, barFrom = 1)
    }

    fun unlink() = work.run(PcLinkActivity.UNLINKING) { engine.unlink() }

    override fun onCleared() = work.left()

    /** One pass, with a bar if there are at least [barFrom] items to send. */
    private suspend fun sync(manual: Boolean, barFrom: Int = Int.MAX_VALUE) {
        fun usable(link: PcLink) = !link.revoked && (manual || link.enabled)

        val link = prefs.pcLinkFlow.first()?.takeIf(::usable) ?: return
        work.status.update { it.copy(activity = PcLinkActivity.SYNCING) }
        val outcome = engine.runOnce(manual, onSent = work::allSent) { sent, total ->
            if (total >= barFrom) work.sending(sent, total)
        }
        // A link that was dropped meanwhile says nothing about the PC.
        val now = prefs.pcLinkFlow.first()
        if (!outcome.reachable && (now == null || now.deviceToken != link.deviceToken || !usable(now))) return
        work.reached(link, outcome.reachable)
        if (!outcome.reachable) work.show(notReached())
    }

    private fun notReached() = if (lanNetwork(app) == null) PcLinkMessage.WIFI_NEEDED else PcLinkMessage.FAILED

    class Factory(context: Context) : ViewModelProvider.Factory {
        private val app = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = PcLinkViewModel(
            app,
            PcSyncEngine.create(app),
            AppPreferencesRepository(app),
            FolioDatabase.getInstance(app).syncDao(),
            PcLinkWork.shared
        ) as T
    }

    private companion object {
        const val TAG = "PcLinkViewModel"
        const val RECHECK_AFTER_MS = 5_000L
    }
}

private const val MAX_DEVICE_NAME = 64

/** The name the PC lists this phone under: the one the user gave it, else its maker and model. */
internal fun pcLinkDeviceName(
    context: Context,
    manufacturer: String = Build.MANUFACTURER.orEmpty(),
    model: String = Build.MODEL.orEmpty()
): String {
    // Readable without a permission. Absent before Android 7.1.
    val chosen = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.trim()
    val name = chosen?.takeIf { it.isNotEmpty() }
        ?: (if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model").trim()
    val capped = name.take(MAX_DEVICE_NAME)
    // Not half of an emoji.
    return (if (capped.lastOrNull()?.isHighSurrogate() == true) capped.dropLast(1) else capped)
        .trim().ifEmpty { "Android" }
}

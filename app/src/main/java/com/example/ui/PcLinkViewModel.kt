package com.example.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.sync.PairingPayload
import com.example.sync.PcStatus
import com.example.sync.PcSyncEngine
import com.example.sync.PcSyncScheduler
import com.example.sync.SyncDao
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
enum class PcLinkActivity { LINKING, SYNCING, UNLINKING }

/** Something to tell the user. The screen puts it into words. */
enum class PcLinkMessage { INVALID_CODE, FAILED, SCANNER_UNAVAILABLE }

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
    val message: PcLinkMessage? = null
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
        val message: PcLinkMessage? = null
    )

    val status = MutableStateFlow(Status())

    fun show(message: PcLinkMessage?) = status.update { it.copy(message = message) }

    fun reached(link: PcLink, reachable: Boolean?) =
        status.update { it.copy(checkedPairing = link.pairedAt, reachable = reachable) }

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
                status.update { it.copy(activity = null) }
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
    private val work: PcLinkWork
) : ViewModel() {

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
            message = status.message
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PcLinkUiState(loading = true))

    init {
        // A background pass that gets through while the screen is open.
        viewModelScope.launch {
            prefs.pcLastSyncFlow.drop(1).collect { at ->
                val link = prefs.pcLinkFlow.first()
                if (at != null && link != null) work.reached(link, true)
            }
        }
    }

    /** Looks for the PC, when the screen opens. */
    fun refreshStatus() {
        viewModelScope.launch {
            val link = prefs.pcLinkFlow.first()
            // Work in progress finds out by itself.
            if (link == null || link.revoked || work.status.value.activity != null) return@launch
            work.reached(link, null)
            try {
                val status = engine.checkPc() ?: return@launch
                work.reached(link, status != PcStatus.UNREACHABLE)
                if (status == PcStatus.OK) {
                    work.status.update { if (it.message == PcLinkMessage.FAILED) it.copy(message = null) else it }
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
        scanner.startScan()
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
        work.run(PcLinkActivity.LINKING) {
            if (engine.pairWith(payload, pcLinkDeviceName(app))) {
                sync(manual = false)
            } else {
                work.show(PcLinkMessage.FAILED)
            }
        }
    }

    /** Calls the engine itself: WorkManager may never run on a Wi-Fi network without internet. */
    fun syncNow() = work.run(PcLinkActivity.SYNCING) { sync(manual = true) }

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
        sync(manual = false)
    }

    fun unlink() = work.run(PcLinkActivity.UNLINKING) { engine.unlink() }

    override fun onCleared() = work.show(null)

    private suspend fun sync(manual: Boolean) {
        val link = prefs.pcLinkFlow.first()?.takeIf { it.isActive } ?: return
        work.status.update { it.copy(activity = PcLinkActivity.SYNCING) }
        val outcome = engine.runOnce(manual)
        work.reached(link, outcome.reachable)
        if (!outcome.reachable) work.show(PcLinkMessage.FAILED)
    }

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

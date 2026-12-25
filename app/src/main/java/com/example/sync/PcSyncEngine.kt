package com.example.sync

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.example.data.AppPreferencesRepository
import com.example.data.DocumentLockedException
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.data.PdfDao
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.data.UnreadablePdfException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** What a pass did. [pending] is what still waits to be sent. */
data class SyncOutcome(
    val uploaded: Int,
    val downloaded: Int,
    val pending: Int,
    val reachable: Boolean,
    val unauthorized: Boolean,
    /** False if something of the PC's was not even looked at, though the PC may be there. */
    val complete: Boolean = reachable
)

/** How an attempt to pair ended. */
enum class PairResult { PAIRED, CODE_REFUSED, UNREACHABLE }

/** How an address the user typed turned out. Only [SAVED] and [REVOKED] change anything. */
enum class AddressResult { SAVED, REVOKED, OTHER_DEVICE, NO_ANSWER, NO_WIFI }

/** Sends this phone's documents and images to the paired PC and takes in the PC's PDFs. */
class PcSyncEngine internal constructor(
    context: Context,
    private val repository: PdfRepository,
    private val dao: PdfDao,
    private val syncDao: SyncDao,
    private val prefs: AppPreferencesRepository,
    private val clientFactory: (PcLink, PcEndpoint) -> PcSyncApi,
    private val findEndpoint: suspend (Context, PcLink) -> PcEndpoint?,
    private val content: PcSyncContent,
    private val backoff: RetryBackoff = pullBackoff,
    private val uploadBackoff: RetryBackoff = sharedUploadBackoff,
    /** Items there was not enough memory to prepare, once, as kind, key and fingerprint. */
    private val outOfMemory: MutableSet<Triple<String, String, String>> = outOfMemoryItems,
    /** For what nobody waits for. */
    private val background: CoroutineScope = backgroundScope,
    /** Asks who answers at an address. A quick one is one of many to try. */
    private val probe: suspend (PcLink, PcEndpoint, quick: Boolean) -> PcProbe = { link, endpoint, quick ->
        val app = context.applicationContext
        val client = if (!quick) {
            PcSyncClient(link, endpoint, app)
        } else {
            PcSyncClient(link, endpoint, app, PcDiscovery.OTHER_PORT_CONNECT_TIMEOUT_MS, STATUS_READ_TIMEOUT_MS)
        }
        client.probe()
    },
    /** How long trying a typed address may take altogether. */
    private val addressLimitMs: Long = 20_000
) {
    constructor(
        context: Context,
        repository: PdfRepository,
        dao: PdfDao,
        syncDao: SyncDao,
        prefs: AppPreferencesRepository
    ) : this(
        context, repository, dao, syncDao, prefs,
        clientFactory = { link, endpoint -> PcSyncClient(link, endpoint, context.applicationContext) },
        findEndpoint = { app, link -> PcDiscovery.findReachableEndpoint(app, link) },
        content = PcSyncContent(context.applicationContext, repository, dao)
    )

    private val app = context.applicationContext

    /** Why a pass ends before everything is done. */
    private enum class Stop { UNREACHABLE, UNAUTHORIZED, UNLINKED }

    suspend fun collectLocalItems(): List<LocalItem> = withContext(Dispatchers.IO) { content.items(syncDao.all()) }

    /**
     * One pass in both directions. What fails is left for the next pass and does not hold up the rest.
     * A [manual] pass, asked for by the user, runs even with automatic sync switched off, and retries at
     * once what failed before. [onProgress] is told how many of the items to send have been
     * sent: before the first and after each. [onSent] is called when the sending is over and the PC's
     * files are next.
     */
    suspend fun runOnce(
        manual: Boolean = false,
        onSent: () -> Unit = {},
        onProgress: (sent: Int, total: Int) -> Unit = { _, _ -> }
    ): SyncOutcome = withContext(Dispatchers.IO) {
        passes.withLock {
            if (manual) {
                backoff.clear()
                uploadBackoff.clear()
            }
            content.clearCache()
            repository.deleteStagingFiles()
            val link = prefs.pcLinkFlow.first()?.takeIf { it.allows(manual) }
                ?: return@withLock outcome(Progress(), reachable = false)
            // Those held back stay pending.
            val planned = markPending().filterNot { uploadBackoff.isWaiting(backoffKey(it), it.fingerprint) }
            val endpoint = findEndpoint(app, link) ?: return@withLock outcome(Progress(), reachable = false)

            val client = clientFactory(link, endpoint)
            val progress = Progress()
            val stop = upload(client, link, manual, planned, progress, onProgress)
                ?: run {
                    onSent()
                    pull(client, link, manual, progress)
                }
            // The token only stops working when the PC removed this phone; the owner has to link again.
            if (stop == Stop.UNAUTHORIZED) prefs.setPcRevoked(link.deviceToken)
            if (stop == null) prefs.setPcLastSync(link.deviceToken, System.currentTimeMillis())
            outcome(progress, reachable = stop != Stop.UNREACHABLE, unauthorized = stop == Stop.UNAUTHORIZED)
        }
    }

    /** Whether the paired PC answers right now. Null if none is paired. A removed link is noted. */
    suspend fun checkPc(): PcStatus? = withContext(Dispatchers.IO) {
        val link = prefs.pcLinkFlow.first() ?: return@withContext null
        val endpoint = findEndpoint(app, link) ?: return@withContext PcStatus.UNREACHABLE
        val status = clientFactory(link, endpoint).checkStatus()
        if (status == PcStatus.UNAUTHORIZED) prefs.setPcRevoked(link.deviceToken)
        status
    }

    /**
     * Tries the address the user typed for the paired PC, with its certificate, and remembers it if
     * that PC answers there. It takes no lock: it must not wait for a pass that is looking for the PC.
     */
    suspend fun useAddress(address: PcAddress): AddressResult = withContext(Dispatchers.IO) {
        val link = prefs.pcLinkFlow.first() ?: return@withContext AddressResult.NO_ANSWER
        if (lanNetwork(app) == null) return@withContext AddressResult.NO_WIFI
        var otherDevice = false
        // Only the asking is cut off, never the saving of what it found.
        val found = withTimeoutOrNull(addressLimitMs) {
            for ((index, endpoint) in address.endpoints(link.port).withIndex()) {
                val answer = probe(link, endpoint, index > 0)
                if (answer == PcProbe.PAIRED || answer == PcProbe.UNAUTHORIZED) {
                    return@withTimeoutOrNull endpoint to answer
                }
                if (answer == PcProbe.OTHER_DEVICE) otherDevice = true
            }
            null
        }
        if (found == null) {
            return@withContext if (otherDevice) AddressResult.OTHER_DEVICE else AddressResult.NO_ANSWER
        }
        val (endpoint, answer) = found
        prefs.setPcLastEndpoint(link.fingerprintHex, endpoint.host, endpoint.port)
        if (answer == PcProbe.PAIRED) return@withContext AddressResult.SAVED
        prefs.setPcRevoked(link.deviceToken)
        AddressResult.REVOKED
    }

    /**
     * Pairs with the PC of a scanned QR code. Each time, what is on the phone by then counts as already
     * there and is not sent. The PC's files are not marked: those are wanted. A failure changes nothing.
     * The same PC is asked to forget the pairing this one replaces, so it does not list the phone twice.
     */
    suspend fun pairWith(payload: PairingPayload, deviceName: String): PairResult = withContext(Dispatchers.IO) {
        var replaced: PcLink? = null
        passes.withLock {
            val link = when (val answer = pair(payload, deviceName)) {
                is PairAnswer.Paired -> answer.link
                PairAnswer.Refused -> return@withContext PairResult.CODE_REFUSED
                PairAnswer.NoAnswer -> return@withContext PairResult.UNREACHABLE
            }
            val old = prefs.pcLinkFlow.first()
            val registry = syncDao.all()
            val fromPc = registry.filter { it.state == "FROM_PC" }.map { it.localKey }.toSet()
            val existing = content.items(registry).filter { it.kind != "PDF" || it.localKey !in fromPc }
            // Together: a new baseline under the old link would drop what waited to be sent over it.
            withContext(NonCancellable) {
                syncDao.replacePhoneItems(SyncPlanner.baseline(existing))
                // Last: with a link but no baseline, a crash here would send the whole library.
                prefs.setPcLink(link)
            }
            if (old != null && old.fingerprintHex == link.fingerprintHex && old.deviceToken != link.deviceToken) {
                // It answers where the new pairing was just made.
                replaced = old.copy(port = link.port, lastHost = link.lastHost)
            }
        }
        PcSyncScheduler.ensurePeriodic(app)
        PcSyncScheduler.requestSoon(app)
        replaced?.let { unpairReplaced(it) }
        PairResult.PAIRED
    }

    /** Best effort: the new pairing stands whatever happens here. */
    private suspend fun unpairReplaced(old: PcLink) {
        val host = old.lastHost ?: return
        try {
            withTimeoutOrNull(REPLACED_UNPAIR_TIMEOUT_MS) { clientFactory(old, PcEndpoint(host, old.port)).unpair() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Old pairing not removed: ${e.javaClass.simpleName}")
        }
    }

    /** Sends everything on the phone, including what was there before pairing. */
    suspend fun queueAllExisting() = withContext(Dispatchers.IO) {
        passes.withLock {
            if (prefs.pcLinkFlow.first() == null) return@withLock
            // By id: the same image may be registered under another spelling of the volume.
            val known = syncDao.all().filter { it.kind == "IMAGE" }.mapNotNull { imageId(it.localKey) }.toSet()
            content.galleryImages().filter { imageId(it) !in known }.forEach { syncDao.edit("IMAGE", it) }
            val registry = syncDao.all()
            SyncPlanner.allAsPending(content.items(registry), registry).forEach { syncDao.upsert(it) }
        }
        PcSyncScheduler.requestSoon(app)
    }

    /** Forgets the PC. Returns once that is done; the PC is told in the background, if it can be found. */
    suspend fun unlink() = withContext(Dispatchers.IO) {
        val link = prefs.pcLinkFlow.first()
        prefs.setPcLink(null)
        PcSyncScheduler.cancelAll(app) // Also ends a pass in progress, which would hold the lock.
        passes.withLock {
            if (prefs.pcLinkFlow.first() == null) syncDao.forgetPhoneItems()
        }
        if (link != null) background.launch { tellUnlinked(link) }
        Unit
    }

    private suspend fun tellUnlinked(link: PcLink) {
        try {
            withTimeoutOrNull(UNLINK_NOTICE_TIMEOUT_MS) {
                findEndpoint(app, link)?.let { clientFactory(link, it).unpair() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "PC not told of the unlink: ${e.javaClass.simpleName}")
        }
    }

    /** The first answer the PC gives, at the addresses of the code or else at those it advertises. */
    private suspend fun pair(payload: PairingPayload, deviceName: String): PairAnswer {
        if (lanNetwork(app) == null) return PairAnswer.NoAnswer
        suspend fun at(endpoints: List<PcEndpoint>): PairAnswer? {
            for (endpoint in endpoints) {
                val answer = PcSyncClient.pair(payload, endpoint, deviceName, app)
                if (answer != PairAnswer.NoAnswer) return answer
            }
            return null
        }

        val fromQr = payload.hosts.map { PcEndpoint(it, payload.port) }
        return at(fromQr)
            ?: at(
                PcDiscovery.discoverNsd(app, payload.fingerprintHex.take(PcDiscovery.FINGERPRINT_PREFIX_LENGTH))
                    .filter { it !in fromQr }
            )
            ?: PairAnswer.NoAnswer
    }

    /**
     * Plans the uploads and stores them as PENDING, so that they are counted and kept while the PC is
     * away. Rows of unsent items that were deleted are dropped.
     */
    private suspend fun markPending(): List<LocalItem> {
        val registry = syncDao.all()
        val items = content.items(registry)
        val present = items.map { it.kind to it.localKey }.toSet()
        registry.filter { it.state in WAITING && (it.kind to it.localKey) !in present && content.isGone(it) }
            .forEach { syncDao.delete(it.id) }

        val planned = SyncPlanner.plan(items, registry)
        SyncPlanner.allAsPending(planned, registry).forEach { syncDao.upsert(it) }
        return planned
    }

    private suspend fun upload(
        client: PcSyncApi,
        link: PcLink,
        manual: Boolean,
        planned: List<LocalItem>,
        progress: Progress,
        onProgress: (Int, Int) -> Unit
    ): Stop? {
        onProgress(0, planned.size)
        for (item in planned) {
            if (!isCurrent(link, manual)) return Stop.UNLINKED
            var stop: Stop? = null
            val prepared = prepare(item)
            val row = if (prepared is Prepared.Unsendable) {
                SyncPlanner.skipped(syncDao.find(item.kind, item.localKey), item)
            } else {
                val ready = prepared as? Prepared.Ready
                val result = try {
                    if (ready == null) {
                        UploadResult.BUSY
                    } else {
                        client.upload(wireKind(item), wireKey(item), item.title, ready.sha256, ready.file)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    // A PC that refuses the token can also look like a broken connection.
                    stop = connectionProblem(client)
                    if (stop == Stop.UNAUTHORIZED) UploadResult.UNAUTHORIZED else UploadResult.BUSY
                } catch (e: Exception) {
                    Log.w(TAG, "Item not sent: ${e.javaClass.simpleName}")
                    UploadResult.BUSY
                } finally {
                    ready?.let { content.release(it.file) }
                }
                if (result == UploadResult.SAVED || result == UploadResult.UNCHANGED) {
                    uploadBackoff.succeeded(backoffKey(item))
                } else if (ready != null && stop == null && result != UploadResult.UNAUTHORIZED) {
                    // Sent in full for nothing, a file open on the PC for example.
                    uploadBackoff.failed(backoffKey(item), item.fingerprint)
                }
                SyncPlanner.afterUpload(syncDao.find(item.kind, item.localKey), item, result, ready?.sha256.orEmpty())
                    ?: return Stop.UNAUTHORIZED
            }
            syncDao.upsert(row)
            if (row.state == "SYNCED") progress.uploaded++
            onProgress(progress.uploaded, planned.size)
            if (stop != null) return stop
        }
        return null
    }

    private sealed interface Prepared {
        class Ready(val file: File, val sha256: String) : Prepared

        /** Too large or not readable, and that will not change by itself. */
        object Unsendable : Prepared

        /** Not now: the item is gone, or there is no room for a copy of it. */
        object NotNow : Prepared
    }

    private suspend fun prepare(item: LocalItem): Prepared {
        var tooLarge = false
        val failure = try {
            val file = content.fileFor(item) ?: return Prepared.NotNow
            if (file.length() <= MAX_BYTES) return Prepared.Ready(file, sha256Hex(file))
            content.release(file)
            return Prepared.Unsendable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        } catch (e: OutOfMemoryError) { // Its pages may be too large to render on this phone.
            tooLarge = true
            e
        }
        Log.w(TAG, "Item not readable: ${failure.javaClass.simpleName}")
        // Memory may only have been short for a moment, so the first time it is left waiting.
        if (tooLarge && outOfMemory.add(Triple(item.kind, item.localKey, item.fingerprint))) return Prepared.NotNow
        return if (content.isStorageLow()) Prepared.NotNow else Prepared.Unsendable
    }

    private suspend fun pull(client: PcSyncApi, link: PcLink, manual: Boolean, progress: Progress): Stop? {
        val files = try {
            client.listPcFiles()
        } catch (e: PcUnauthorizedException) {
            return Stop.UNAUTHORIZED
        } catch (e: IOException) {
            progress.listFailed = true
            return connectionProblem(client)
        }
        val listed = files.map { it.fileId }.toSet()
        for (file in files) {
            if (!isCurrent(link, manual)) return Stop.UNLINKED
            // Twice: the download and the copy in the library exist side by side for a moment.
            if (file.size > MAX_BYTES || file.size * 2 > content.cacheDir.usableSpace) continue
            val sha = file.sha256.lowercase()
            if (backoff.isWaiting(file.fileId, sha)) continue
            val failure: Throwable? = try {
                take(client, file, sha, listed, progress)
                backoff.succeeded(file.fileId)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: DocumentLockedException) {
                null // The user locked it just now. It is taken in once unlocked.
            } catch (e: DownloadFailedException) {
                connectionProblem(client)?.let { return it }
                e
            } catch (e: Exception) {
                e
            } catch (e: OutOfMemoryError) {
                e
            }
            if (failure != null) {
                Log.w(TAG, "PC file not taken in: ${failure.javaClass.simpleName}")
                backoff.failed(file.fileId, sha)
            }
        }
        return null
    }

    private class DownloadFailedException : IOException()

    /** Brings one PC file up to date in the library. Throws if that fails. */
    private suspend fun take(client: PcSyncApi, file: PcFile, sha: String, listed: Set<String>, progress: Progress) {
        val pcRows = syncDao.all().filter { it.kind == "PC_PDF" }
        val row = pcRows.find { it.localKey == file.fileId }
        if (row?.sentSha256 == sha) return

        // Null if the user deleted it.
        val doc = row?.linkedDocId?.let { dao.getDocumentById(it) }
        if (row?.linkedDocId == null) {
            // Renamed on the PC, or its registry was rebuilt: the same document under a new id. If the user
            // deleted that document, it stays deleted under the new id too.
            val twins = pcRows.filter { it.sentSha256 == sha && it.linkedDocId != null }
            val twin = twins.firstOrNull { isAlive(it.linkedDocId) } ?: twins.firstOrNull()
            if (twin != null) {
                syncDao.edit("PC_PDF", file.fileId) {
                    it.copy(state = "SYNCED", sentSha256 = sha, linkedDocId = twin.linkedDocId)
                }
                return
            }
            // It may have come back from the backup in Drive.
            content.documentWith(file.size, sha)?.let { same ->
                syncDao.linkToPc(same.id, content.fingerprintOf(same), file.fileId, sha)
                return
            }
        } else {
            // Deleted on the phone: it stays deleted.
            if (doc == null) return
            // Its protected copy cannot be made again without the password. Once unlocked it is updated.
            if (doc.isLocked) return
        }
        // Two PC files with the same content share a document until one of them changes.
        val shared = pcRows.any { it.linkedDocId == doc?.id && it.localKey != file.fileId && it.localKey in listed }

        val temp = content.tempFile()
        try {
            if (!client.download(file.fileId, temp, sha)) throw DownloadFailedException()
            val result = if (doc == null || shared) {
                repository.importSyncedPdf(temp, titleOf(file), file.fileId, sha)
            } else {
                repository.replaceDocumentFile(doc.id, temp).onSuccess { markReplaced(doc, file.fileId, sha) }
            }
            when (val failure = result.exceptionOrNull()) {
                null -> progress.downloaded++
                // Stored, as no retry can help: only a new version is tried again.
                is UnreadablePdfException ->
                    syncDao.edit("PC_PDF", file.fileId) { it.copy(state = "SYNCED", sentSha256 = sha) }
                else -> throw failure
            }
        } finally {
            temp.delete()
        }
    }

    private suspend fun markReplaced(doc: PdfDocumentEntity, fileId: String, sha: String) {
        val fingerprint = content.fingerprintOf(doc)
        syncDao.edit("PDF", doc.id.toString()) {
            it.copy(state = "FROM_PC", fingerprint = fingerprint, sentSha256 = sha)
        }
        // Last: until it is written, the next pass replaces the file again.
        syncDao.edit("PC_PDF", fileId) { it.copy(sentSha256 = sha) }
    }

    private suspend fun isAlive(docId: Long?) = docId != null && dao.getDocumentById(docId) != null

    private suspend fun isCurrent(link: PcLink, manual: Boolean): Boolean {
        val now = prefs.pcLinkFlow.first()
        return now != null && now.allows(manual) && now.deviceToken == link.deviceToken
    }

    /** The user's switch is about automatic passes only. A removed link allows nothing. */
    private fun PcLink.allows(manual: Boolean) = if (manual) !revoked else isActive

    /** After a failed request: null if the PC is fine and only that request failed. */
    private suspend fun connectionProblem(client: PcSyncApi): Stop? = when (client.checkStatus()) {
        PcStatus.OK -> null
        PcStatus.UNAUTHORIZED -> Stop.UNAUTHORIZED
        PcStatus.UNREACHABLE -> Stop.UNREACHABLE
    }

    private class Progress(var uploaded: Int = 0, var downloaded: Int = 0, var listFailed: Boolean = false)

    private suspend fun outcome(progress: Progress, reachable: Boolean, unauthorized: Boolean = false) =
        SyncOutcome(
            progress.uploaded, progress.downloaded, syncDao.pendingCount(), reachable, unauthorized,
            complete = reachable && !progress.listFailed
        )

    companion object {
        private const val TAG = "PcSyncEngine"
        private const val REPLACED_UNPAIR_TIMEOUT_MS = 3_000L
        private const val UNLINK_NOTICE_TIMEOUT_MS = 30_000L
        private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val WAITING = setOf("PENDING", "SKIPPED")

        // One at a time in the whole process: a pass must never see half of what another one does.
        private val passes = Mutex()

        // Kept between passes, each of which has its own engine. An app restart forgets it.
        private val pullBackoff = RetryBackoff(SystemClock::elapsedRealtime)
        private val sharedUploadBackoff = RetryBackoff(SystemClock::elapsedRealtime)
        private val outOfMemoryItems: MutableSet<Triple<String, String, String>> = ConcurrentHashMap.newKeySet()

        fun create(context: Context): PcSyncEngine {
            val app = context.applicationContext
            val database = FolioDatabase.getInstance(app)
            val repository = PdfRepository(app, database.pdfDao())
            return PcSyncEngine(app, repository, database.pdfDao(), database.syncDao(), AppPreferencesRepository(app))
        }

        private fun backoffKey(item: LocalItem) = "${item.kind}:${item.localKey}"

        private fun wireKind(item: LocalItem) = if (item.kind == "IMAGE") "image" else "pdf"

        // The PC takes only plain characters in a key, which a content URI is not made of. A copy shares
        // the docId of its document, which is all digits, so a letter sets the two apart.
        private fun wireKey(item: LocalItem) = when (item.kind) {
            "PDF" -> item.localKey
            "PDF_COPY" -> "a${item.localKey}"
            else -> sha256Hex(item.localKey)
        }

        private fun imageId(key: String) = if (key.startsWith("content:")) Uri.parse(key).lastPathSegment else null

        private fun titleOf(file: PcFile): String {
            val name = file.name
            val title = if (name.endsWith(".pdf", ignoreCase = true)) name.dropLast(4) else name
            return title.ifBlank { "PDF" }
        }
    }
}

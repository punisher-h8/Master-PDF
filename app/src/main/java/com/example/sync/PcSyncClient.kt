package com.example.sync

import android.content.Context
import android.net.Network
import android.util.Base64
import com.example.data.PcLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.SocketException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

enum class UploadResult { SAVED, UNCHANGED, BUSY, REJECTED, UNAUTHORIZED }

enum class PcStatus { OK, UNAUTHORIZED, UNREACHABLE }

/** Who answers at an address. [OTHER_DEVICE] holds another certificate and was told nothing. */
enum class PcProbe { PAIRED, UNAUTHORIZED, OTHER_DEVICE, NO_ANSWER }

data class PcFile(val fileId: String, val name: String, val sha256: String, val size: Long)

/** How the PC answered a pairing code. */
sealed interface PairAnswer {
    data class Paired(val link: PcLink) : PairAnswer

    /** The code has expired or was already used. */
    object Refused : PairAnswer

    object NoAnswer : PairAnswer
}

/** The PC no longer accepts this phone's token. */
class PcUnauthorizedException : IOException("The PC removed this link")

private const val CONNECT_TIMEOUT_MS = 4_000
private const val READ_TIMEOUT_MS = 60_000

/** A status answer needs no work on the PC, unlike a transfer that it hashes and stores. */
internal const val STATUS_READ_TIMEOUT_MS = 3_000

/** The PC holds a request for changes for up to 25 seconds. */
private const val CHANGES_READ_TIMEOUT_MS = 35_000

/** Makes the unconnected connection for a URL, pinned fingerprint and network. */
internal typealias Connector = (URL, String, Network?) -> HttpsURLConnection

/** The largest file the PC takes. Larger ones are not fetched from it either. */
internal const val MAX_BYTES = 500L * 1024 * 1024

// What can stand in a URL path segment as it is. The PC limits item keys to 200 characters.
private val SAFE_SEGMENT = Regex("[A-Za-z0-9._~-]{1,200}")
private val SHA256_HEX = Regex("[0-9a-fA-F]{64}")

/** What the sync engine asks of the PC. */
interface PcSyncApi {
    suspend fun checkStatus(): PcStatus

    /**
     * [kind] is "pdf" or "image". Anything the PC would refuse is REJECTED without connecting.
     * Throws IOException when the PC cannot be reached or fails; the upload can be tried again.
     */
    suspend fun upload(kind: String, itemKey: String, title: String, sha256: String, file: File): UploadResult

    /** Throws [PcUnauthorizedException] if the link was removed, IOException on any other failure. */
    suspend fun listPcFiles(): List<PcFile>

    /**
     * Writes the file to [target], replacing it only once everything has arrived. Returns false and
     * leaves [target] as it was on failure.
     */
    suspend fun download(fileId: String, target: File, expectedSha256: String? = null): Boolean

    /** Asks the PC to forget this phone. Best effort: an unreachable PC is not an error. */
    suspend fun unpair()
}

/**
 * The PC's HTTPS API (`SyncServer` on the PC side), at one of its endpoints. With a [context],
 * requests go over Wi-Fi or Ethernet and fail when there is neither. Nothing about a request is logged.
 */
class PcSyncClient internal constructor(
    private val link: PcLink,
    private val endpoint: PcEndpoint,
    private val context: Context?,
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
    private val connector: Connector = ::pinnedConnection
) : PcSyncApi, PcChangesApi {
    constructor(link: PcLink, endpoint: PcEndpoint, context: Context? = null) :
        this(link, endpoint, context, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)

    suspend fun status(): Boolean = checkStatus() == PcStatus.OK

    override suspend fun checkStatus(): PcStatus = when (probe()) {
        PcProbe.PAIRED -> PcStatus.OK
        PcProbe.UNAUTHORIZED -> PcStatus.UNAUTHORIZED
        PcProbe.OTHER_DEVICE, PcProbe.NO_ANSWER -> PcStatus.UNREACHABLE
    }

    suspend fun probe(): PcProbe = try {
        request("GET", "/v1/status", configure = {
            readTimeout = minOf(readTimeoutMs, STATUS_READ_TIMEOUT_MS)
        }) { connection ->
            when (connection.responseCode) {
                200 -> PcProbe.PAIRED
                401 -> PcProbe.UNAUTHORIZED
                else -> PcProbe.NO_ANSWER
            }
        }
    } catch (e: IOException) {
        // The pinned trust manager's refusal is somewhere down the chain of causes.
        val refused = generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }
        if (refused) PcProbe.OTHER_DEVICE else PcProbe.NO_ANSWER
    }

    override suspend fun changes(since: Long?): ChangesAnswer = request(
        "GET", if (since == null) "/v1/changes" else "/v1/changes?since=$since",
        configure = { readTimeout = CHANGES_READ_TIMEOUT_MS }
    ) { connection ->
        when (val code = connection.responseCode) {
            200 -> ChangesAnswer.Version(json { JSONObject(connection.text()).getLong("version") })
            401 -> ChangesAnswer.Unauthorized
            404 -> ChangesAnswer.NotSupported
            else -> throw IOException("HTTP $code")
        }
    }

    override suspend fun upload(kind: String, itemKey: String, title: String, sha256: String, file: File): UploadResult {
        val length = file.length()
        if ((kind != "pdf" && kind != "image") || !isSafeSegment(itemKey) || title.isEmpty() ||
            !SHA256_HEX.matches(sha256) || length > MAX_BYTES
        ) return UploadResult.REJECTED

        return request("PUT", "/v1/files/$kind/$itemKey", configure = {
            // Headers cannot carry the title as it is.
            val flags = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
            setRequestProperty("X-Title", Base64.encodeToString(title.toByteArray(Charsets.UTF_8), flags))
            setRequestProperty("X-Sha256", sha256)
            setRequestProperty("Content-Type", "application/octet-stream")
            doOutput = true
            setFixedLengthStreamingMode(length)
        }) { connection ->
            file.inputStream().use { input ->
                try {
                    connection.outputStream.use { output -> copy(input, output, length) }
                } catch (e: IOException) {
                    // The PC may refuse (401, 413) before it has read the body.
                    val code = try {
                        connection.responseCode
                    } catch (ignored: IOException) {
                        -1
                    }
                    return@request refusal(code) ?: throw e
                }
            }
            val code = connection.responseCode
            if (code != 200) return@request refusal(code) ?: throw IOException("HTTP $code")
            when (json { JSONObject(connection.text()).getString("result") }) {
                "saved" -> UploadResult.SAVED
                "unchanged" -> UploadResult.UNCHANGED
                else -> throw IOException("Unexpected answer")
            }
        }
    }

    override suspend fun listPcFiles(): List<PcFile> = request("GET", "/v1/files?origin=pc") { connection ->
        when (val code = connection.responseCode) {
            200 -> json {
                val files = JSONArray(connection.text())
                List(files.length()) { index ->
                    val file = files.getJSONObject(index)
                    PcFile(
                        file.getString("fileId"), file.getString("name"),
                        file.getString("sha256"), file.getLong("size")
                    )
                }
            }
            401 -> throw PcUnauthorizedException()
            else -> throw IOException("HTTP $code")
        }
    }

    override suspend fun download(fileId: String, target: File, expectedSha256: String?): Boolean {
        if (!isSafeSegment(fileId)) return false
        return try {
            request("GET", "/v1/files/$fileId/content", configure = {
                // Compression would hide the real length.
                setRequestProperty("Accept-Encoding", "identity")
            }) { connection ->
                if (connection.responseCode != 200) return@request false
                val declared = connection.getHeaderField("Content-Length")?.toLongOrNull()
                val folder = target.absoluteFile.parentFile ?: return@request false
                folder.mkdirs()
                val temp = File.createTempFile(".pc-sync-", ".part", folder)
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    var total = 0L
                    connection.inputStream.use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (total <= MAX_BYTES) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                total += read
                            }
                            output.fd.sync()
                        }
                    }
                    val sha = digest.digest().joinToString("") { "%02x".format(it) }
                    ensureActive()
                    total <= MAX_BYTES &&
                        (declared == null || total == declared) &&
                        (expectedSha256 == null || sha.equals(expectedSha256, ignoreCase = true)) &&
                        moveIntoPlace(temp, target)
                } finally {
                    temp.delete()
                }
            }
        } catch (e: IOException) {
            false
        }
    }

    override suspend fun unpair() {
        try {
            request("DELETE", "/v1/pair") { it.responseCode }
        } catch (e: IOException) {
            // The token stays on the PC until the owner removes the phone there.
        }
    }

    private suspend fun <T> request(
        method: String,
        path: String,
        configure: HttpsURLConnection.() -> Unit = {},
        exchange: suspend CoroutineScope.(HttpsURLConnection) -> T
    ): T {
        val url = URL("https", endpoint.host, endpoint.port, path)
        return call(url, link.fingerprintHex, context, connector, {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = method
            setRequestProperty("Authorization", "Bearer ${link.deviceToken}")
            configure()
        }, exchange)
    }

    companion object {
        /** Exchanges the one-time code for a token. */
        suspend fun pair(
            payload: PairingPayload,
            endpoint: PcEndpoint,
            deviceName: String,
            context: Context? = null
        ): PairAnswer = try {
            val body = JSONObject().put("code", payload.code).put("deviceName", deviceName)
                .toString().toByteArray(Charsets.UTF_8)
            val url = URL("https", endpoint.host, endpoint.port, "/v1/pair")
            call(url, payload.fingerprintHex, context, ::pinnedConnection, {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }) { connection ->
                connection.outputStream.use { it.write(body) }
                val code = connection.responseCode
                if (code == 403) return@call PairAnswer.Refused
                if (code != 200) return@call PairAnswer.NoAnswer
                val answer = json { JSONObject(connection.text()) }
                val link = PcLink(
                    pcName = json { answer.getString("pcName") },
                    fingerprintHex = payload.fingerprintHex,
                    deviceToken = json { answer.getString("token") },
                    port = endpoint.port,
                    qrHosts = payload.hosts,
                    lastHost = endpoint.host,
                    enabled = true,
                    pairedAt = System.currentTimeMillis()
                )
                PairAnswer.Paired(link)
            }
        } catch (e: IOException) {
            PairAnswer.NoAnswer
        }
    }
}

private fun isSafeSegment(value: String) = SAFE_SEGMENT.matches(value) && value != "." && value != ".."

/**
 * Renames [source] to [target]. Android replaces an existing target in that one step. Where a rename
 * cannot, the old file is moved aside first and put back if the new one still does not get there.
 */
internal fun moveIntoPlace(source: File, target: File, rename: (File, File) -> Boolean = File::renameTo): Boolean {
    if (rename(source, target)) return true
    if (!target.exists()) return false
    val aside = File(target.absoluteFile.parentFile, ".pc-sync-${UUID.randomUUID()}.old")
    if (!rename(target, aside)) return false
    if (rename(source, target)) {
        aside.delete()
        return true
    }
    rename(aside, target)
    return false
}

// The statuses that answer an upload for good; null for anything else.
private fun refusal(code: Int): UploadResult? = when (code) {
    401 -> UploadResult.UNAUTHORIZED
    409 -> UploadResult.BUSY
    400, 413, 422 -> UploadResult.REJECTED
    else -> null
}

/** Runs one exchange off the main thread. Cancelling the coroutine disconnects it. */
private suspend fun <T> call(
    url: URL,
    fingerprintHex: String,
    context: Context?,
    connector: Connector,
    configure: HttpsURLConnection.() -> Unit,
    exchange: suspend CoroutineScope.(HttpsURLConnection) -> T
): T = withContext(Dispatchers.IO) {
    fun open(network: Network?) = connector(url, fingerprintHex, network).apply {
        useCaches = false
        configure()
    }

    val current = AtomicReference<HttpsURLConnection>()
    // Waits for the cancellation on another thread while this one is blocked in the exchange.
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            current.get()?.disconnect()
        }
    }
    try {
        // Never without Wi-Fi: the default network could be mobile data.
        val network = context?.let { lanNetwork(it) ?: throw IOException("No Wi-Fi") }
        var opened = open(network).also(current::set)
        try {
            opened.connect()
        } catch (e: SocketException) {
            // A VPN can forbid going around it, and may still let its users reach the LAN.
            ensureActive()
            if (e is ConnectException || context == null) throw e
            if (!isVpnActive(context) || lanNetwork(context) == null) throw e
            opened = open(null).also(current::set)
            opened.connect()
        }
        ensureActive()
        exchange(opened)
    } catch (e: IOException) {
        ensureActive() // A disconnect on cancellation surfaces as an IOException.
        throw e
    } finally {
        watcher.cancel()
    }
}

private fun CoroutineScope.copy(input: InputStream, output: OutputStream, length: Long) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = length
    while (remaining > 0) {
        ensureActive()
        val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (read < 0) throw IOException("The file became shorter while it was being sent")
        output.write(buffer, 0, read)
        remaining -= read
    }
}

private fun HttpsURLConnection.text(): String = inputStream.bufferedReader().use { it.readText() }

// A PC that answers with something else is a failed request, not a crash.
private inline fun <T> json(read: () -> T): T = try {
    read()
} catch (e: JSONException) {
    throw IOException("Unexpected answer", e)
}

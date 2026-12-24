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
import java.net.SocketException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

enum class UploadResult { SAVED, UNCHANGED, BUSY, REJECTED, UNAUTHORIZED }

enum class PcStatus { OK, UNAUTHORIZED, UNREACHABLE }

data class PcFile(val fileId: String, val name: String, val sha256: String, val size: Long)

/** The PC no longer accepts this phone's token. */
class PcUnauthorizedException : IOException("The PC removed this link")

private const val CONNECT_TIMEOUT_MS = 4_000
private const val READ_TIMEOUT_MS = 60_000
private const val MAX_BYTES = 500L * 1024 * 1024

// What can stand in a URL path segment as it is. The PC limits item keys to 200 characters.
private val SAFE_SEGMENT = Regex("[A-Za-z0-9._~-]{1,200}")
private val SHA256_HEX = Regex("[0-9a-fA-F]{64}")

/**
 * The PC's HTTPS API (`SyncServer` on the PC side), at one of its addresses. Pass a [context] so
 * that requests go over Wi-Fi. Nothing about a request is logged.
 */
class PcSyncClient(private val link: PcLink, private val host: String, private val context: Context? = null) {

    suspend fun status(): Boolean = checkStatus() == PcStatus.OK

    suspend fun checkStatus(): PcStatus = try {
        request("GET", "/v1/status") { connection ->
            when (connection.responseCode) {
                200 -> PcStatus.OK
                401 -> PcStatus.UNAUTHORIZED
                else -> PcStatus.UNREACHABLE
            }
        }
    } catch (e: IOException) {
        PcStatus.UNREACHABLE
    }

    /**
     * [kind] is "pdf" or "image". Anything the PC would refuse is REJECTED without connecting.
     * Throws IOException when the PC cannot be reached or fails; the upload can be tried again.
     */
    suspend fun upload(kind: String, itemKey: String, title: String, sha256: String, file: File): UploadResult {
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

    /** Throws [PcUnauthorizedException] if the link was removed, IOException on any other failure. */
    suspend fun listPcFiles(): List<PcFile> = request("GET", "/v1/files?origin=pc") { connection ->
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

    /**
     * Writes the file to [target], replacing it only once everything has arrived. Returns false and
     * leaves [target] as it was on failure.
     */
    suspend fun download(fileId: String, target: File, expectedSha256: String? = null): Boolean {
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
                        // Android replaces the target in the rename; Windows, where tests run, does not.
                        (temp.renameTo(target) || (target.delete() && temp.renameTo(target)))
                } finally {
                    temp.delete()
                }
            }
        } catch (e: IOException) {
            false
        }
    }

    /** Asks the PC to forget this phone. Best effort: an unreachable PC is not an error. */
    suspend fun unpair() {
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
    ): T = call(URL("https", host, link.port, path), link.fingerprintHex, context, {
        requestMethod = method
        setRequestProperty("Authorization", "Bearer ${link.deviceToken}")
        configure()
    }, exchange)

    companion object {
        /** Exchanges the one-time code for a token. Returns null if that fails. */
        suspend fun pair(
            payload: PairingPayload,
            host: String,
            deviceName: String,
            context: Context? = null
        ): PcLink? = try {
            val body = JSONObject().put("code", payload.code).put("deviceName", deviceName)
                .toString().toByteArray(Charsets.UTF_8)
            call(URL("https", host, payload.port, "/v1/pair"), payload.fingerprintHex, context, {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }) { connection ->
                connection.outputStream.use { it.write(body) }
                if (connection.responseCode != 200) return@call null
                val answer = json { JSONObject(connection.text()) }
                PcLink(
                    pcName = json { answer.getString("pcName") },
                    fingerprintHex = payload.fingerprintHex,
                    deviceToken = json { answer.getString("token") },
                    port = payload.port,
                    qrHosts = payload.hosts,
                    lastHost = host,
                    enabled = true,
                    pairedAt = System.currentTimeMillis()
                )
            }
        } catch (e: IOException) {
            null
        }
    }
}

private fun isSafeSegment(value: String) = SAFE_SEGMENT.matches(value) && value != "." && value != ".."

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
    configure: HttpsURLConnection.() -> Unit,
    exchange: suspend CoroutineScope.(HttpsURLConnection) -> T
): T = withContext(Dispatchers.IO) {
    fun open(network: Network?) = pinnedConnection(url, fingerprintHex, network).apply {
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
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
        val network = context?.let(::lanNetwork)
        var opened = open(network).also(current::set)
        try {
            opened.connect()
        } catch (e: SocketException) {
            // A VPN can forbid going around it; then the default network is the way.
            if (network == null) throw e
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

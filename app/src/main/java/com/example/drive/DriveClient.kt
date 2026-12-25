package com.example.drive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpRetryException
import java.net.MalformedURLException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

/** A backup in Drive. [sha256] is what the app noted when it uploaded the file. */
data class DriveFile(
    val id: String,
    val name: String,
    val size: Long,
    val md5: String?,
    val sha256: String?,
    val modifiedTime: String,
    /** Set if the document was locked with a password in the app. */
    val lockHash: String? = null
) {
    fun holds(pdf: LocalPdf) = size == pdf.size && md5 == pdf.md5

    fun hasSameContentAs(other: DriveFile) = md5 != null && md5 == other.md5 && size == other.size
}

/** What the backup asks of Drive. Everything throws a [DriveException], or an IOException of the network. */
interface DriveApi {
    /** The files in the app's folder, or those with this name. */
    suspend fun list(name: String? = null): List<DriveFile>

    /** Creates the file of a project, or gives [existingId] the new content. */
    suspend fun upload(existingId: String?, projectId: String, pdf: LocalPdf, lockHash: String? = null): DriveFile

    /** Notes the lock of the document beside its file, or that it has none. */
    suspend fun setLock(fileId: String, lockHash: String?)

    /** Writes the file to [target], which only exists afterwards if all of it arrived as it was uploaded. */
    suspend fun download(file: DriveFile, target: File)

    /** A file that is already gone is not an error. */
    suspend fun delete(fileId: String)
}

/**
 * Uploads that were cut short, so that the next pass goes on with them: WorkManager ends a pass after ten
 * minutes, which a large file may need more than once. Only in memory, as an address is a permission.
 */
class UploadSessions {
    private val addresses = ConcurrentHashMap<String, URL>()

    internal operator fun get(key: String): URL? = addresses[key]
    internal operator fun set(key: String, address: URL) = addresses.set(key, address)
    internal fun remove(key: String) = addresses.remove(key)
    fun clear() = addresses.clear()

    companion object {
        val shared = UploadSessions()
    }
}

private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 60_000
private const val MAX_FAILURES = 4
private const val FILE_FIELDS = "id,name,size,md5Checksum,modifiedTime,appProperties"
private val RATE_LIMITS =
    setOf("rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded", "sharingRateLimitExceeded")
private val MISSING_SCOPE =
    setOf("insufficientPermissions", "insufficientScopes", "ACCESS_TOKEN_SCOPE_INSUFFICIENT")

/** The Drive v3 REST API, as far as the backup needs it. Nothing about a request is logged. */
class DriveClient internal constructor(
    private val account: DriveAccount,
    private val authorizer: DriveAuthorizer,
    private val sessions: UploadSessions,
    private val baseUrl: String,
    private val wait: suspend (Long) -> Unit,
    private val connect: (URL) -> HttpsURLConnection
) : DriveApi {
    constructor(account: DriveAccount, authorizer: DriveAuthorizer) : this(
        account, authorizer, UploadSessions.shared, "https://www.googleapis.com", { delay(it) },
        { it.openConnection() as HttpsURLConnection }
    )

    override suspend fun list(name: String?): List<DriveFile> {
        val files = mutableListOf<DriveFile>()
        var page: String? = null
        do {
            val query = buildString {
                append("spaces=appDataFolder&pageSize=1000&fields=").append(encode("nextPageToken,files($FILE_FIELDS)"))
                if (name != null) append("&q=").append(encode("name = '$name'"))
                page?.let { append("&pageToken=").append(encode(it)) }
            }
            val answer = authorized { token ->
                exchange(URL("$baseUrl/drive/v3/files?$query"), token) { JSONObject(it.success()) }
            }
            json {
                val array = answer.optJSONArray("files") ?: JSONArray()
                repeat(array.length()) { files += driveFile(array.getJSONObject(it)) }
            }
            page = answer.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return files
    }

    override suspend fun delete(fileId: String) {
        try {
            authorized { token ->
                exchange(URL("$baseUrl/drive/v3/files/${encode(fileId)}"), token, { requestMethod = "DELETE" }) { it.success() }
            }
        } catch (e: DriveNotFoundException) {
            // Already gone.
        }
    }

    override suspend fun setLock(fileId: String, lockHash: String?) {
        val properties = JSONObject().put("isLocked", JSONObject.NULL).put("lockHash", JSONObject.NULL).withLock(lockHash)
        val body = JSONObject().put("appProperties", properties).toString().toByteArray(Charsets.UTF_8)
        authorized { token ->
            exchange(URL("$baseUrl/drive/v3/files/${encode(fileId)}?fields=id"), token, {
                requestMethod = "POST"
                setRequestProperty("X-HTTP-Method-Override", "PATCH")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }, { it.write(body) }) { it.success() }
        }
    }

    override suspend fun download(file: DriveFile, target: File) {
        val folder = target.absoluteFile.parentFile!!
        folder.mkdirs()
        if (folder.usableSpace < file.size) throw DriveNoSpaceException()
        var complete = false
        try {
            authorized { token ->
                // Compression would hide the real length.
                val identity: HttpsURLConnection.() -> Unit = { setRequestProperty("Accept-Encoding", "identity") }
                exchange(URL("$baseUrl/drive/v3/files/${encode(file.id)}?alt=media"), token, identity) { connection ->
                    if (connection.code() != 200) throw connection.failure()
                    receive(connection, file, target)
                }
            }
            complete = true
        } finally {
            if (!complete) target.delete()
        }
    }

    private fun CoroutineScope.receive(connection: HttpsURLConnection, file: DriveFile, target: File) {
        val sha256 = MessageDigest.getInstance("SHA-256")
        val md5 = MessageDigest.getInstance("MD5")
        var total = 0L
        connection.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    sha256.update(buffer, 0, read)
                    md5.update(buffer, 0, read)
                    total += read
                }
                output.fd.sync()
            }
        }
        if (total < file.size) throw IOException("The download ended early")
        val intact = if (file.sha256 != null) {
            file.sha256.equals(sha256.digest().toHex(), ignoreCase = true)
        } else {
            file.md5.equals(md5.digest().toHex(), ignoreCase = true)
        }
        if (!intact) throw DriveChecksumException()
    }

    private sealed interface Step {
        class Done(val file: DriveFile) : Step

        /** Drive has the first [next] bytes and waits for the rest. */
        class Received(val next: Long) : Step
    }

    override suspend fun upload(existingId: String?, projectId: String, pdf: LocalPdf, lockHash: String?): DriveFile {
        require(isProjectId(projectId)) { "Not a project id" }
        val key = "${account.uid}/$projectId/$existingId/${pdf.sha256}"
        var session = sessions[key]
        // Whether Drive has to be asked how much it has.
        var unsure = session != null
        var offset = 0L
        var received = 0L
        var failures = 0
        var restarted = false
        var refusedToken = false
        while (true) {
            currentCoroutineContext().ensureActive()
            // What was sent is of the file as it was read. The rest must not come from another one.
            if (pdf.isReplaced()) {
                sessions.remove(key)
                throw DriveFileChangedException()
            }
            if (session == null) {
                session = startSession(existingId, projectId, pdf, lockHash)
                sessions[key] = session
                unsure = false
                offset = 0
            }
            val token = authorizer.token(account)
            var failure: IOException? = null
            try {
                when (val step = if (unsure) askProgress(session, token, pdf) else send(session, token, pdf, offset)) {
                    is Step.Done -> {
                        sessions.remove(key)
                        if (!step.file.holds(pdf) || step.file.sha256 != pdf.sha256) throw DriveChecksumException()
                        return step.file
                    }
                    is Step.Received -> {
                        if (step.next > received) {
                            received = step.next
                            failures = 0
                        } else if (!unsure) {
                            failure = DriveTransientException(308)
                        }
                        offset = step.next
                        unsure = false
                    }
                }
            } catch (e: DriveUnauthorizedException) {
                if (refusedToken) throw DrivePermissionException()
                refusedToken = true
                authorizer.clear(token)
                unsure = true
            } catch (e: DriveNotFoundException) {
                // The session has expired.
                sessions.remove(key)
                if (restarted) throw DriveTransientException(404)
                restarted = true
                session = null
            } catch (e: DriveTransientException) {
                // Asked too often: that is for the next pass.
                if (e.code < 500) throw e
                failure = e
            } catch (e: DriveException) {
                sessions.remove(key)
                throw e
            } catch (e: IOException) {
                failure = e
            }
            if (failure != null) {
                failures++
                if (failures > MAX_FAILURES) throw failure
                wait(1_000L shl (failures - 1))
                unsure = true
            }
        }
    }

    private suspend fun startSession(existingId: String?, projectId: String, pdf: LocalPdf, lockHash: String?): URL {
        val properties = JSONObject().put("projectId", projectId).put("sha256", pdf.sha256)
        // Null takes away what an earlier version had.
        if (existingId != null) properties.put("isLocked", JSONObject.NULL).put("lockHash", JSONObject.NULL)
        val metadata = JSONObject()
            .put("name", driveFileName(projectId))
            .put("mimeType", "application/pdf")
            .put("appProperties", properties.withLock(lockHash))
        // An update cannot name the folder.
        if (existingId == null) metadata.put("parents", JSONArray().put("appDataFolder"))
        val body = metadata.toString().toByteArray(Charsets.UTF_8)
        val file = existingId?.let { "/${encode(it)}" }.orEmpty()
        val url = URL("$baseUrl/upload/drive/v3/files$file?uploadType=resumable&fields=${encode(FILE_FIELDS)}")
        val address = authorized { token ->
            exchange(url, token, {
                requestMethod = "POST"
                // HttpsURLConnection does not know PATCH everywhere.
                if (existingId != null) setRequestProperty("X-HTTP-Method-Override", "PATCH")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("X-Upload-Content-Type", "application/pdf")
                setRequestProperty("X-Upload-Content-Length", pdf.size.toString())
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }, { it.write(body) }) { connection ->
                connection.success()
                connection.getHeaderField("Location")
            }
        }
        val session = try {
            URL(address)
        } catch (e: MalformedURLException) {
            throw DriveRejectedException("no upload address")
        }
        // The token goes there too.
        val trusted = session.host == url.host || session.host.endsWith(".googleapis.com")
        if (session.protocol != "https" || !trusted) throw DriveRejectedException("unexpected upload address")
        return session
    }

    private suspend fun askProgress(session: URL, token: String, pdf: LocalPdf): Step =
        exchange(session, token, {
            requestMethod = "PUT"
            setRequestProperty("Content-Range", "bytes */${pdf.size}")
            doOutput = true
            setFixedLengthStreamingMode(0)
        }, { }) { it.step() }

    private suspend fun send(session: URL, token: String, pdf: LocalPdf, offset: Long): Step =
        exchange(session, token, {
            requestMethod = "PUT"
            setRequestProperty("Content-Range", "bytes $offset-${pdf.size - 1}/${pdf.size}")
            setRequestProperty("Content-Type", "application/pdf")
            doOutput = true
            setFixedLengthStreamingMode(pdf.size - offset)
        }, { copy(pdf, offset, it) }) { it.step() }

    private fun CoroutineScope.copy(pdf: LocalPdf, offset: Long, output: OutputStream) {
        val source = try {
            RandomAccessFile(pdf.file, "r").apply { seek(offset) }
        } catch (e: IOException) {
            throw DriveLocalFileException()
        }
        source.use {
            // Once it is open, a file that takes its place no longer matters.
            if (pdf.isReplaced()) throw DriveFileChangedException()
            val buffer = ByteArray(64 * 1024)
            var remaining = pdf.size - offset
            while (remaining > 0) {
                ensureActive()
                val read = try {
                    it.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                } catch (e: IOException) {
                    throw DriveLocalFileException()
                }
                if (read < 0) throw DriveLocalFileException()
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
    }

    private fun HttpsURLConnection.step(): Step = when (code()) {
        200, 201 -> Step.Done(json { driveFile(JSONObject(text())) })
        308 -> {
            // "bytes=0-42", or nothing if nothing has arrived.
            val last = getHeaderField("Range")?.substringAfterLast('-')?.toLongOrNull()
            Step.Received(if (last == null) 0 else last + 1)
        }
        else -> throw failure()
    }

    /** Runs [block] with a token, and once more with a new one if Drive refuses that. */
    private suspend fun <T> authorized(block: suspend (String) -> T): T {
        val token = authorizer.token(account)
        return try {
            block(token)
        } catch (e: DriveUnauthorizedException) {
            authorizer.clear(token)
            val fresh = authorizer.token(account)
            try {
                block(fresh)
            } catch (e: DriveUnauthorizedException) {
                throw DrivePermissionException()
            }
        }
    }

    /** One request, off the main thread. Cancelling the coroutine disconnects it. */
    private suspend fun <T> exchange(
        url: URL,
        token: String,
        configure: HttpsURLConnection.() -> Unit = {},
        send: (CoroutineScope.(OutputStream) -> Unit)? = null,
        read: CoroutineScope.(HttpsURLConnection) -> T
    ): T = withContext(Dispatchers.IO) {
        val connection = connect(url).apply {
            useCaches = false
            // The token is for Google only.
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            configure()
        }
        // Waits for the cancellation on another thread while this one is blocked in the request.
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                connection.disconnect()
            }
        }
        try {
            if (send != null) {
                try {
                    connection.outputStream.use { send(it) }
                } catch (e: DriveException) {
                    throw e // Of the file on the phone.
                } catch (e: IOException) {
                    // Drive may refuse before it has read the body.
                    ensureActive()
                    val refused = try {
                        connection.code() >= 400
                    } catch (ignored: IOException) {
                        false
                    }
                    throw if (refused) connection.failure() else e
                }
            }
            json { read(connection) }
        } catch (e: IOException) {
            ensureActive() // A disconnect on cancellation surfaces as an IOException.
            throw e
        } finally {
            watcher.cancel()
            connection.disconnect()
        }
    }
}

private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")

// A body that was streamed cannot be sent again after a 401, and that is reported as an exception.
private fun HttpsURLConnection.code(): Int = try {
    responseCode
} catch (e: HttpRetryException) {
    e.responseCode()
}

private fun HttpsURLConnection.text() = inputStream.bufferedReader().use { it.readText() }

private fun HttpsURLConnection.success(): String {
    if (code() !in 200..299) throw failure()
    return text()
}

/** What an answer that is not a success means. */
private fun HttpsURLConnection.failure(): DriveException {
    val code = code()
    return when {
        code == 401 -> DriveUnauthorizedException()
        code == 404 || code == 410 -> DriveNotFoundException()
        code == 429 || code >= 500 -> DriveTransientException(code)
        code == 403 -> {
            val reasons = reasons()
            when {
                "storageQuotaExceeded" in reasons -> DriveFullException()
                reasons.any { it in RATE_LIMITS } -> DriveTransientException(code)
                reasons.any { it in MISSING_SCOPE } -> DrivePermissionException()
                else -> DriveRejectedException("HTTP 403")
            }
        }
        else -> DriveRejectedException("HTTP $code")
    }
}

private fun HttpsURLConnection.reasons(): Set<String> = try {
    val error = JSONObject(errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()).getJSONObject("error")
    listOf("errors", "details").flatMap { list ->
        val entries = error.optJSONArray(list) ?: JSONArray()
        List(entries.length()) { entries.optJSONObject(it)?.optString("reason").orEmpty() }
    }.toSet()
} catch (e: JSONException) {
    emptySet()
} catch (e: IOException) {
    emptySet()
}

// Drive allows 124 bytes for a name and its value. The hash has 97.
private fun JSONObject.withLock(lockHash: String?): JSONObject =
    if (lockHash == null) this else put("isLocked", "true").put("lockHash", lockHash)

private fun lockOf(properties: JSONObject?): String? =
    properties?.takeIf { it.optString("isLocked") == "true" }?.optString("lockHash")?.ifEmpty { null }

private fun driveFile(json: JSONObject) = DriveFile(
    id = json.getString("id"),
    name = json.optString("name"),
    size = json.optString("size").toLongOrNull() ?: 0,
    md5 = json.optString("md5Checksum").ifEmpty { null },
    sha256 = json.optJSONObject("appProperties")?.optString("sha256")?.ifEmpty { null },
    modifiedTime = json.optString("modifiedTime"),
    lockHash = lockOf(json.optJSONObject("appProperties"))
)

// Something between the phone and Google answered, a Wi-Fi login page for example.
private inline fun <T> json(read: () -> T): T = try {
    read()
} catch (e: JSONException) {
    throw IOException("Unexpected answer")
}

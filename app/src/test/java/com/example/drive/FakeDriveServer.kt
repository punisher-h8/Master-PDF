package com.example.drive

import com.example.sync.TestHttpsServer
import com.example.sync.pinnedConnection
import com.example.sync.reply
import com.sun.net.httpserver.HttpExchange
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest

internal fun hex(algorithm: String, bytes: ByteArray) =
    MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it) }

/** Hands out tokens without Google. */
class FakeAuthorizer(var token: String = "token-1") : DriveAuthorizer {
    val cleared = mutableListOf<String>()
    val accounts = mutableListOf<DriveAccount>()

    /** Runs before a token is given, and may throw instead. */
    var before: suspend () -> Unit = {}

    override suspend fun token(account: DriveAccount): String {
        accounts += account
        before()
        return token
    }

    override suspend fun clear(token: String) {
        cleared += token
        this.token = "token-${cleared.size + 1}"
    }
}

/** What the app uses of the Drive v3 API, on this computer. */
class FakeDriveServer : AutoCloseable {
    class Stored(val id: String, var name: String, var properties: JSONObject, var bytes: ByteArray, var time: Int)
    private class Session(val fileId: String?, val metadata: JSONObject, val total: Int, var bytes: ByteArray = ByteArray(0))

    val https = TestHttpsServer()
    val files = LinkedHashMap<String, Stored>()
    private val sessions = LinkedHashMap<String, Session>()
    private var clock = 0

    /** Answers instead of Drive, if it returns true. */
    @Volatile
    var intercept: (HttpExchange, TestHttpsServer.Request) -> Boolean = { _, _ -> false }

    /** Changes what is stored of an upload, as a broken transfer would. */
    var damage: (ByteArray) -> ByteArray = { it }
    var pageSize = 1000

    val requests get() = https.requests
    fun count(method: String, start: String) = requests.count { it.method == method && it.path.startsWith(start) }

    init {
        https.handler = { exchange, request -> if (!intercept(exchange, request)) answer(exchange, request) }
    }

    fun client(
        authorizer: DriveAuthorizer = FakeAuthorizer(),
        account: DriveAccount = DriveAccount("alice", "alice@example.com"),
        sessions: UploadSessions = UploadSessions(),
        wait: suspend (Long) -> Unit = {}
    ) = DriveClient(
        account, authorizer, sessions, "https://127.0.0.1:${https.port}", wait,
        connect = { pinnedConnection(it, https.fingerprint, null) }
    )

    fun put(name: String, text: String, sha: String? = hex("SHA-256", text.toByteArray())): Stored {
        val properties = JSONObject()
        if (sha != null) properties.put("sha256", sha)
        return Stored("f${++clock}", name, properties, text.toByteArray(), clock).also { files[it.id] = it }
    }

    fun expireSessions() = sessions.clear()

    fun error(exchange: HttpExchange, code: Int, reason: String) = exchange.reply(
        code, JSONObject().put("error", JSONObject().put("code", code).put("errors", JSONArray().put(JSONObject().put("reason", reason)))).toString()
    )

    private fun json(file: Stored) = JSONObject()
        .put("id", file.id).put("name", file.name).put("size", file.bytes.size.toString())
        .put("md5Checksum", hex("MD5", file.bytes)).put("appProperties", file.properties)
        .put("modifiedTime", "2026-01-01T00:00:%02d.000Z".format(file.time))

    private fun answer(exchange: HttpExchange, request: TestHttpsServer.Request) {
        val path = request.path.substringBefore('?')
        val query = request.path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val id = path.substringAfterLast('/')
        when {
            path.startsWith("/upload/") && "upload_id" in query -> receive(exchange, request, query.getValue("upload_id"))
            path.startsWith("/upload/") -> {
                val update = request.header("X-HTTP-Method-Override") == "PATCH"
                if (update && id !in files) return error(exchange, 404, "notFound")
                val key = "s${++clock}"
                sessions[key] = Session(
                    id.takeIf { update }, JSONObject(request.body.decodeToString()),
                    request.header("X-Upload-Content-Length")!!.toInt()
                )
                exchange.responseHeaders.add("Location", "https://127.0.0.1:${https.port}/upload/drive/v3/files?upload_id=$key")
                exchange.reply(200)
            }
            path == "/drive/v3/files" -> {
                check(query["spaces"] == "appDataFolder")
                val name = query["q"]?.substringAfter("name = '")?.substringBefore("'")
                val all = files.values.filter { name == null || it.name == name }
                val from = query["pageToken"]?.toInt() ?: 0
                val answer = JSONObject().put("files", JSONArray(all.drop(from).take(pageSize).map(::json)))
                if (from + pageSize < all.size) answer.put("nextPageToken", "${from + pageSize}")
                exchange.reply(200, answer.toString())
            }
            id !in files -> error(exchange, 404, "notFound")
            request.header("X-HTTP-Method-Override") == "PATCH" -> {
                merge(files.getValue(id).properties, JSONObject(request.body.decodeToString()).getJSONObject("appProperties"))
                exchange.reply(200, json(files.getValue(id)).toString())
            }
            request.method == "DELETE" -> {
                files.remove(id)
                exchange.reply(204)
            }
            else -> {
                val bytes = files.getValue(id).bytes
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
                exchange.close()
            }
        }
    }

    private fun receive(exchange: HttpExchange, request: TestHttpsServer.Request, key: String) {
        val session = sessions[key] ?: return error(exchange, 404, "notFound")
        val range = request.header("Content-Range")!!.removePrefix("bytes ").substringBefore('/')
        if (range != "*") {
            check(range.substringBefore('-').toInt() == session.bytes.size) { "Resumed at the wrong place" }
            session.bytes += request.body
        }
        if (session.bytes.size < session.total) return incomplete(exchange, session.bytes.size)
        sessions.remove(key)
        val bytes = damage(session.bytes)
        val file = session.fileId?.let(files::getValue)?.also {
            it.bytes = bytes
            it.time = ++clock
        } ?: Stored("f${++clock}", "", JSONObject(), bytes, clock).also { files[it.id] = it }
        file.name = session.metadata.getString("name")
        merge(file.properties, session.metadata.getJSONObject("appProperties"))
        exchange.reply(200, json(file).toString())
    }

    /** As Drive does it: what is not named stays, null removes, and 124 bytes are the limit. */
    private fun merge(properties: JSONObject, changes: JSONObject) {
        for (key in changes.keys()) {
            if (changes.isNull(key)) {
                properties.remove(key)
            } else {
                check((key + changes.getString(key)).toByteArray().size <= 124) { "Property too long" }
                properties.put(key, changes.getString(key))
            }
        }
    }

    private fun incomplete(exchange: HttpExchange, received: Int) {
        if (received > 0) exchange.responseHeaders.add("Range", "bytes=0-${received - 1}")
        exchange.reply(308)
    }

    /** Takes only the first [bytes] of the next upload and then drops the connection. */
    fun dropAfter(bytes: Int) {
        var dropped = false
        intercept = { exchange, request ->
            val key = request.path.substringAfter("upload_id=", "")
            if (!dropped && request.method == "PUT" && key.isNotEmpty()) {
                dropped = true
                sessions.getValue(key).bytes += request.body.copyOf(bytes)
                exchange.close()
                true
            } else false
        }
    }

    override fun close() = https.close()
}

fun pdfOf(file: File) = LocalPdf.read(file)

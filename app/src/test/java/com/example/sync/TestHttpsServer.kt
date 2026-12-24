package com.example.sync

import com.example.data.PcLink
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** A local HTTPS server with a throwaway self-signed certificate made by keytool when the tests run. */
class TestHttpsServer : AutoCloseable {

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    val requests = CopyOnWriteArrayList<Request>()

    /** Answers a request. The default is an empty 404. */
    @Volatile
    var handler: (HttpExchange, Request) -> Unit = { exchange, _ -> exchange.reply(404) }

    /** False to answer without taking the body, as the PC does when it refuses an upload. */
    @Volatile
    var readsBody = true

    private val executor = Executors.newCachedThreadPool()
    private val server = HttpsServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(keyStore, PASSWORD)
        val context = SSLContext.getInstance("TLS")
        context.init(keys.keyManagers, null, null)
        httpsConfigurator = HttpsConfigurator(context)
        this.executor = this@TestHttpsServer.executor
        createContext("/") { exchange ->
            val request = Request(
                exchange.requestMethod,
                exchange.requestURI.rawPath + (exchange.requestURI.rawQuery?.let { "?$it" } ?: ""),
                exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() },
                if (readsBody) exchange.requestBody.readBytes() else ByteArray(0)
            )
            requests.add(request)
            handler(exchange, request)
        }
        start()
    }

    val port: Int get() = server.address.port

    val fingerprint: String get() = CertPin.sha256Hex(keyStore.getCertificate("test").encoded)

    fun link(fingerprintHex: String = fingerprint) = PcLink(
        pcName = "PC", fingerprintHex = fingerprintHex, deviceToken = "test-token", port = port,
        qrHosts = listOf("127.0.0.1"), lastHost = null, enabled = true, pairedAt = 1L
    )

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        private val PASSWORD = "throwaway".toCharArray()

        private val keyStore: KeyStore by lazy {
            val file = File.createTempFile("pc-sync-test", ".p12").apply { delete() }
            try {
                val keytool = File(System.getProperty("java.home"), "bin/keytool").absolutePath
                val process = ProcessBuilder(
                    keytool, "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048",
                    "-dname", "CN=Master PDF Sync test", "-validity", "2", "-storetype", "PKCS12",
                    "-keystore", file.absolutePath, "-storepass", String(PASSWORD), "-keypass", String(PASSWORD)
                ).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0) { output }
                KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD) } }
            } finally {
                file.delete()
            }
        }
    }
}

fun HttpExchange.reply(status: Int, body: String = "") {
    val bytes = body.toByteArray()
    sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
    if (bytes.isNotEmpty()) responseBody.write(bytes)
    close()
}

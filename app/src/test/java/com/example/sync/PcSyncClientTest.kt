package com.example.sync

import android.content.Context
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.SocketException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcSyncClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = TestHttpsServer()
    private val client = PcSyncClient(server.link(), PcEndpoint("127.0.0.1", server.port))
    private val content = "%PDF-1.7 test".toByteArray()
    private val sha = sha256(content)

    @After
    fun tearDown() = server.close()

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun source(bytes: ByteArray = content) = folder.newFile().apply { writeBytes(bytes) }

    private fun answer(status: Int, body: String = "") {
        server.handler = { exchange, _ -> exchange.reply(status, body) }
    }

    private suspend fun upload(file: File = source(), itemKey: String = "doc-7") =
        client.upload("pdf", itemKey, "تقرير: 1?.pdf", sha, file)

    @Test
    fun upload_sendsExactRequest() = runBlocking {
        answer(200, """{"result":"saved"}""")
        assertEquals(UploadResult.SAVED, upload())
        val request = server.requests.single()
        assertEquals("PUT", request.method)
        assertEquals("/v1/files/pdf/doc-7", request.path)
        assertEquals("Bearer test-token", request.header("Authorization"))
        val title = request.header("X-Title")!!
        assertFalse(title.contains('=') || title.contains('+') || title.contains('/'))
        assertEquals("تقرير: 1?.pdf", String(Base64.getUrlDecoder().decode(title), Charsets.UTF_8))
        assertEquals(sha, request.header("X-Sha256"))
        assertEquals(content.size.toString(), request.header("Content-Length"))
        assertArrayEquals(content, request.body)
    }

    @Test
    fun upload_mapsStatusCodes() = runBlocking {
        answer(200, """{"result":"unchanged"}""")
        assertEquals(UploadResult.UNCHANGED, upload())
        val expected = mapOf(
            409 to UploadResult.BUSY, 401 to UploadResult.UNAUTHORIZED, 400 to UploadResult.REJECTED,
            413 to UploadResult.REJECTED, 422 to UploadResult.REJECTED
        )
        for ((status, result) in expected) {
            answer(status)
            assertEquals("HTTP $status", result, upload())
        }
        answer(500)
        assertThrows(IOException::class.java) { runBlocking { upload() } }
        Unit
    }

    /** A connection that does what the test says, without any network. */
    private class FakeConnection(
        url: URL,
        private val connectError: IOException? = null,
        private val writeError: IOException? = null,
        private val code: Int = 200
    ) : HttpsURLConnection(url) {
        override fun connect() {
            connectError?.let { throw it }
        }

        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) {
                writeError?.let { throw it }
            }
        }

        override fun getResponseCode(): Int = if (code < 0) throw IOException("No response") else code
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    private fun fakeClient(context: Context? = null, connection: (URL, Network?) -> HttpsURLConnection) = PcSyncClient(
        server.link(), PcEndpoint("127.0.0.1", 1), context, 4_000, 60_000
    ) { url, _, network -> connection(url, network) }

    // The PC may refuse an upload and close before it has taken the body.
    @Test
    fun upload_writeFails_answersWithTheResponseCode() = runBlocking {
        val broken = IOException("Broken pipe")
        fun uploadWith(code: Int) = runCatching {
            runBlocking {
                fakeClient { url, _ -> FakeConnection(url, writeError = broken, code = code) }
                    .upload("pdf", "doc-7", "t.pdf", sha, source())
            }
        }
        assertEquals(UploadResult.UNAUTHORIZED, uploadWith(401).getOrThrow())
        assertEquals(UploadResult.REJECTED, uploadWith(413).getOrThrow())
        // No answer, or one that does not explain it: the write failure is what happened.
        for (code in listOf(-1, 200, 500)) {
            assertEquals("HTTP $code", "Broken pipe", uploadWith(code).exceptionOrNull()!!.message)
        }
    }

    @Test
    fun requests_goOverWifiOrNotAtAll() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tried = mutableListOf<Network?>()
        val client = fakeClient(context) { url, network ->
            tried.add(network)
            FakeConnection(url)
        }
        addWifiNetwork(context)
        assertEquals(PcStatus.OK, client.checkStatus())
        assertNotNull(tried.single())

        tried.clear()
        addNetwork(context, NetworkCapabilities.TRANSPORT_CELLULAR)
        assertEquals(PcStatus.UNREACHABLE, client.checkStatus())
        noNetwork(context)
        assertEquals(PcStatus.UNREACHABLE, client.checkStatus())
        assertThrows(IOException::class.java) {
            runBlocking { client.upload("pdf", "doc-7", "t.pdf", sha, source()) }
        }
        assertEquals(emptyList<Network?>(), tried)

        // Nor when the Wi-Fi is there but refuses.
        addWifiNetwork(context)
        val refused = fakeClient(context) { url, network ->
            tried.add(network)
            FakeConnection(url, connectError = SocketException("EPERM"))
        }
        assertEquals(PcStatus.UNREACHABLE, refused.checkStatus())
        assertNotNull(tried.single())
    }

    @Test
    fun aVpnThatForbidsGoingAroundIt_isUsed_butOnlyWithWifi() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tried = mutableListOf<Network?>()
        fun client(error: IOException) = fakeClient(context) { url, network ->
            tried.add(network)
            FakeConnection(url, connectError = if (network != null) error else null)
        }
        addWifiNetwork(context)
        addActiveVpn(context)
        assertEquals(PcStatus.OK, client(SocketException("EPERM")).checkStatus())
        assertEquals(2, tried.size)
        assertNotNull(tried[0])
        assertNull(tried[1])

        // The PC being off is no reason to go through the VPN.
        tried.clear()
        assertEquals(PcStatus.UNREACHABLE, client(ConnectException("refused")).checkStatus())
        assertEquals(1, tried.size)

        tried.clear()
        noNetwork(context)
        addActiveVpn(context)
        assertEquals(PcStatus.UNREACHABLE, client(SocketException("EPERM")).checkStatus())
        assertEquals(emptyList<Network?>(), tried)
    }

    @Test
    fun download_failedReplace_keepsTheOldFile() {
        val temp = source("new".toByteArray())
        val target = source("old".toByteArray())
        // A rename that cannot replace, and cannot move the new file in either.
        assertFalse(moveIntoPlace(temp, target) { from, to -> from != temp && !to.exists() && from.renameTo(to) })
        assertEquals("old", target.readText())
        assertEquals(2, folder.root.list()!!.size)

        assertTrue(moveIntoPlace(temp, target) { from, to -> !to.exists() && from.renameTo(to) })
        assertEquals("new", target.readText())
        assertEquals(listOf(target.name), folder.root.list()!!.toList())
    }

    @Test
    fun secrets_areNotInToString() {
        val link = server.link()
        assertFalse(link.toString().contains("test-token"))
        assertTrue(link.toString().contains("PC"))
        val payload = PairingPayload("PC", listOf("192.168.1.5"), 53317, "a".repeat(64), "s3cret-code")
        assertFalse(payload.toString().contains("s3cret-code"))
        assertTrue(payload.toString().contains("192.168.1.5"))
    }

    @Test
    fun upload_tooLarge_rejectedWithoutConnecting() = runBlocking {
        val huge = folder.newFile()
        RandomAccessFile(huge, "rw").use { it.setLength(524_288_001L) }
        assertEquals(UploadResult.REJECTED, upload(huge))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun upload_unsafeItemKey_rejectedWithoutConnecting() = runBlocking {
        val bad = listOf("", ".", "..", "a/b", "a\\b", "a?b", "a#b", "a%2F", "content://x", "a b", "ع", "k".repeat(201))
        for (key in bad) assertEquals(key, UploadResult.REJECTED, upload(itemKey = key))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun status_tellsUnauthorizedFromUnreachable() = runBlocking {
        answer(200, """{"pcName":"PC","version":"1.1.0"}""")
        assertEquals(PcStatus.OK, client.checkStatus())
        assertTrue(client.status())
        assertEquals("/v1/status", server.requests.last().path)
        answer(401)
        assertEquals(PcStatus.UNAUTHORIZED, client.checkStatus())
        assertFalse(client.status())
        answer(500)
        assertEquals(PcStatus.UNREACHABLE, client.checkStatus())
        assertEquals(PcStatus.UNREACHABLE, PcSyncClient(server.link("0".repeat(64)), PcEndpoint("127.0.0.1", server.port)).checkStatus())
    }

    @Test
    fun listPcFiles_parsesAndReportsUnauthorized() = runBlocking {
        answer(200, """[{"fileId":"f1","name":"ملف.pdf","sha256":"$sha","size":13}]""")
        assertEquals(listOf(PcFile("f1", "ملف.pdf", sha, 13L)), client.listPcFiles())
        assertEquals("/v1/files?origin=pc", server.requests.last().path)
        answer(401)
        assertThrows(PcUnauthorizedException::class.java) { runBlocking { client.listPcFiles() } }
        Unit
    }

    @Test
    fun download_writesTarget_replacingAnOlderOne() = runBlocking {
        server.handler = { exchange, _ ->
            exchange.sendResponseHeaders(200, content.size.toLong())
            exchange.responseBody.write(content)
            exchange.close()
        }
        val target = source("old".toByteArray())
        assertTrue(client.download("f1", target, sha.uppercase()))
        assertArrayEquals(content, target.readBytes())
        assertEquals("/v1/files/f1/content", server.requests.last().path)
        assertEquals(1, target.parentFile!!.list()!!.size)
    }

    @Test
    fun download_truncated_leavesNoFile() = runBlocking {
        server.handler = { exchange, _ ->
            exchange.sendResponseHeaders(200, 1000L)
            exchange.responseBody.write(content)
            exchange.responseBody.flush()
            exchange.close()
        }
        val target = File(folder.root, "new.pdf")
        assertFalse(client.download("f1", target))
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test
    fun download_wrongHashOrError_leavesNoFile() = runBlocking {
        answer(200, "something else")
        val target = File(folder.root, "new.pdf")
        assertFalse(client.download("f1", target, sha))
        answer(404)
        assertFalse(client.download("f1", target))
        assertFalse(client.download("../pair", target))
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test
    fun pair_returnsLink_orWhyNot() = runBlocking {
        val payload = PairingPayload("QR name", listOf("127.0.0.1", "10.0.0.2"), server.port, server.fingerprint, "c0de")
        answer(200, """{"deviceId":"d1","token":"new-token","pcName":"Office"}""")
        val answered = PcSyncClient.pair(payload, PcEndpoint("127.0.0.1", server.port), "Pixel")
        val link = (answered as PairAnswer.Paired).link
        assertEquals("Office", link.pcName)
        assertEquals("new-token", link.deviceToken)
        assertEquals(server.fingerprint, link.fingerprintHex)
        assertEquals(server.port, link.port)
        assertEquals(payload.hosts, link.qrHosts)
        assertEquals("127.0.0.1", link.lastHost)
        assertTrue(link.enabled)
        val request = server.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/v1/pair", request.path)
        assertNull(request.header("Authorization"))
        val sent = JSONObject(String(request.body, Charsets.UTF_8))
        assertEquals("c0de", sent.getString("code"))
        assertEquals("Pixel", sent.getString("deviceName"))

        answer(403)
        assertEquals(PairAnswer.Refused, PcSyncClient.pair(payload, PcEndpoint("127.0.0.1", server.port), "Pixel"))
        answer(500)
        assertEquals(PairAnswer.NoAnswer, PcSyncClient.pair(payload, PcEndpoint("127.0.0.1", server.port), "Pixel"))
    }

    @Test
    fun unpair_deletes_andNeverThrows() = runBlocking {
        answer(204)
        client.unpair()
        assertEquals("DELETE", server.requests.single().method)
        assertEquals("/v1/pair", server.requests.single().path)
        server.close()
        client.unpair()
    }

    @Test
    fun cancellation_disconnectsAWaitingRequest() = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.handler = { exchange, _ ->
            arrived.countDown()
            release.await(30, TimeUnit.SECONDS)
            exchange.close()
        }
        try {
            val job = launch(Dispatchers.IO) { client.checkStatus() }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            delay(200)
            val started = System.nanoTime()
            job.cancelAndJoin()
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(10))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun changes_asksWithAndWithoutAVersion() = runBlocking {
        answer(200, """{"version":9223372036854775000}""")
        assertEquals(ChangesAnswer.Version(9223372036854775000L), client.changes(null))
        assertEquals("/v1/changes", server.requests.last().path)
        assertEquals("Bearer test-token", server.requests.last().header("Authorization"))
        answer(200, """{"version":8}""")
        assertEquals(ChangesAnswer.Version(8), client.changes(7))
        assertEquals("/v1/changes?since=7", server.requests.last().path)
    }

    @Test
    fun changes_tellsAnOlderPcAndARemovedLink_fromAFailure() = runBlocking {
        answer(404)
        assertEquals(ChangesAnswer.NotSupported, client.changes(7))
        answer(401)
        assertEquals(ChangesAnswer.Unauthorized, client.changes(7))
        for ((status, body) in listOf(500 to "", 200 to "not json", 200 to "{}")) {
            answer(status, body)
            assertThrows(IOException::class.java) { runBlocking { client.changes(7) } }
        }
        Unit
    }

    @Test
    fun changes_waitsLongerThanThePcHoldsTheRequest() = runBlocking {
        var timeout = 0
        val client = fakeClient { url, _ ->
            object : HttpsURLConnection(url) {
                override fun connect() = Unit
                override fun getResponseCode(): Int {
                    timeout = readTimeout
                    return 404
                }
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getCipherSuite() = ""
                override fun getLocalCertificates(): Array<Certificate>? = null
                override fun getServerCertificates(): Array<Certificate> = emptyArray()
            }
        }
        client.changes(1)
        assertEquals(35_000, timeout)
    }

    @Test
    fun changes_cancelled_endsAtOnce() = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.handler = { exchange, _ ->
            arrived.countDown()
            release.await(30, TimeUnit.SECONDS)
            exchange.close()
        }
        try {
            val job = launch(Dispatchers.IO) { client.changes(1) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            delay(200)
            val started = System.nanoTime()
            job.cancelAndJoin()
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun changes_sendsNoTokenToAnotherCertificate() = runBlocking {
        val other = PcSyncClient(server.link("0".repeat(64)), PcEndpoint("127.0.0.1", server.port))
        assertThrows(IOException::class.java) { runBlocking { other.changes(null) } }
        assertTrue(server.requests.isEmpty())
    }
}

package com.example.sync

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
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcSyncClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = TestHttpsServer()
    private val client = PcSyncClient(server.link(), "127.0.0.1")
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

    @Test
    fun upload_refusedBeforeTheBodyIsRead_isUnauthorizedOrIoException() = runBlocking {
        server.readsBody = false
        answer(401)
        val large = source(ByteArray(32 * 1024 * 1024))
        // Which of the two depends on whether the answer survives the PC closing the connection.
        val outcome = runCatching { upload(large) }
        println("early refusal: $outcome")
        assertTrue(outcome.getOrNull() == UploadResult.UNAUTHORIZED || outcome.exceptionOrNull() is IOException)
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
        assertEquals(PcStatus.UNREACHABLE, PcSyncClient(server.link("0".repeat(64)), "127.0.0.1").checkStatus())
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
    fun pair_returnsLink_orNull() = runBlocking {
        val payload = PairingPayload("QR name", listOf("127.0.0.1", "10.0.0.2"), server.port, server.fingerprint, "c0de")
        answer(200, """{"deviceId":"d1","token":"new-token","pcName":"Office"}""")
        val link = PcSyncClient.pair(payload, "127.0.0.1", "Pixel")!!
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
        assertNull(PcSyncClient.pair(payload, "127.0.0.1", "Pixel"))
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
}

package com.example.drive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import com.example.pdf.PdfSecurityAndToolsEngine
import com.example.sync.reply
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val drive = FakeDriveServer()
    private val authorizer = FakeAuthorizer()

    @After
    fun tearDown() = drive.close()

    private fun file(text: String = "%PDF1 text") = folder.newFile().apply { writeText(text) }

    private inline fun <reified T : Throwable> assertFails(crossinline action: suspend () -> Unit): T {
        try {
            runBlocking { action() }
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("Nothing was thrown")
        throw IllegalStateException()
    }

    @Test
    fun list_readsEveryPage_onlyOfTheHiddenFolder() = runBlocking {
        drive.pageSize = 2
        for (name in listOf("a.pdf", "b.pdf", "c.pdf")) drive.put(name, name)
        val files = drive.client(authorizer).list()
        assertEquals(listOf("a.pdf", "b.pdf", "c.pdf"), files.map { it.name })
        assertEquals(hex("SHA-256", "a.pdf".toByteArray()), files[0].sha256)
        assertEquals(5L, files[0].size)
        assertEquals(listOf("b.pdf"), drive.client(authorizer).list("b.pdf").map { it.name })
        assertTrue(drive.requests.all { it.header("Authorization") == "Bearer token-1" })
    }

    @Test
    fun upload_createsTheFile_withItsProperties() = runBlocking {
        val source = file()
        val stored = drive.client(authorizer).upload(null, "proj_1", pdfOf(source))
        val file = drive.files.values.single()
        assertEquals(file.id, stored.id)
        assertEquals("proj_1.pdf", file.name)
        assertEquals("proj_1", file.properties.getString("projectId"))
        assertEquals(hex("SHA-256", source.readBytes()), file.properties.getString("sha256"))
        assertEquals(source.readText(), file.bytes.decodeToString())
        val start = drive.requests.first()
        assertTrue(start.body.decodeToString().contains("appDataFolder"))
    }

    @Test
    fun upload_updatesTheFileItIsGiven() = runBlocking {
        val old = drive.put("proj_1.pdf", "old")
        val stored = drive.client(authorizer).upload(old.id, "proj_1", pdfOf(file("%PDF1 new")))
        assertEquals(old.id, stored.id)
        assertEquals("%PDF1 new", drive.files.values.single().bytes.decodeToString())
        // Drive refuses an update that names a parent.
        assertFalse(drive.requests.first().body.decodeToString().contains("parents"))
    }

    @Test
    fun theLock_travelsWithTheFile() = runBlocking {
        val hash = PdfSecurityAndToolsEngine.hashPassword("secret")
        val client = drive.client(authorizer)
        val stored = client.upload(null, "proj_1", pdfOf(file()), hash)
        assertEquals(hash, stored.lockHash)
        assertEquals(hash, client.list().single().lockHash)
        client.setLock(stored.id, null)
        assertNull(client.list().single().lockHash)
        client.setLock(stored.id, hash)
        assertEquals(hash, client.list().single().lockHash)
        assertEquals("proj_1", drive.files.values.single().properties.getString("projectId"))
        // An update without a lock takes the old one away.
        client.upload(stored.id, "proj_1", pdfOf(file("%PDF1 new")), null)
        assertNull(client.list().single().lockHash)
    }

    @Test
    fun update_ofAFileThatIsGone_isNotFound() {
        assertFails<DriveNotFoundException> { drive.client(authorizer).upload("gone", "proj_1", pdfOf(file())) }
    }

    @Test
    fun aDroppedUpload_goesOnWhereItStopped() = runBlocking {
        drive.dropAfter(4)
        val source = file("%PDF1 0123456789")
        drive.client(authorizer).upload(null, "proj_1", pdfOf(source))
        assertEquals(source.readText(), drive.files.values.single().bytes.decodeToString())
        val puts = drive.requests.filter { it.method == "PUT" }.map { it.header("Content-Range") }
        assertEquals(listOf("bytes 0-15/16", "bytes */16", "bytes 4-15/16"), puts)
    }

    @Test
    fun aServerError_isRetriedWithinTheUpload_butNotForever() = runBlocking {
        var left = 2
        drive.intercept = { exchange, request ->
            (request.method == "PUT" && left-- > 0).also { if (it) exchange.reply(503) }
        }
        val waits = mutableListOf<Long>()
        drive.client(authorizer, wait = { waits += it }).upload(null, "proj_1", pdfOf(file()))
        assertEquals(1, drive.files.size)
        assertEquals(2, waits.size)
        assertTrue(waits[1] > waits[0])

        drive.intercept = { exchange, request -> (request.method == "PUT").also { if (it) exchange.reply(503) } }
        val error = assertFails<DriveTransientException> { drive.client(authorizer).upload(null, "proj_2", pdfOf(file())) }
        assertTrue(error.isTransient())
        assertTrue(drive.requests.count { it.method == "PUT" } < 15)
    }

    @Test
    fun aFileReplacedBetweenTwoTries_isNeverMixedWithTheOldOne() {
        val old = drive.put("proj_1.pdf", "%PDF1 before")
        val source = file("%PDF1 0123456789")
        val sessions = UploadSessions()
        drive.dropAfter(4)
        val replace: suspend (Long) -> Unit = {
            source.writeText("%PDF1 abcdefghij")
            source.setLastModified(source.lastModified() + 5_000)
        }
        val pdf = pdfOf(source)
        assertFails<DriveFileChangedException> {
            drive.client(authorizer, sessions = sessions, wait = replace).upload(old.id, "proj_1", pdf)
        }
        assertEquals("%PDF1 before", old.bytes.decodeToString())
        // Changed before the first byte: nothing is sent.
        val puts = drive.count("PUT", "/upload/")
        assertFails<DriveFileChangedException> { drive.client(authorizer, sessions = sessions).upload(old.id, "proj_1", pdf) }
        assertEquals(puts, drive.count("PUT", "/upload/"))
        // The new content starts a session of its own.
        runBlocking { drive.client(authorizer, sessions = sessions).upload(old.id, "proj_1", pdfOf(source)) }
        assertEquals("%PDF1 abcdefghij", old.bytes.decodeToString())
    }

    @Test
    fun anExpiredSession_startsAgain() = runBlocking {
        var first = true
        drive.intercept = { exchange, request ->
            (request.method == "PUT" && first).also {
                if (it) {
                    first = false
                    drive.expireSessions()
                    exchange.reply(503)
                }
            }
        }
        drive.client(authorizer).upload(null, "proj_1", pdfOf(file()))
        assertEquals(1, drive.files.size)
        assertEquals(2, drive.count("POST", "/upload/"))
    }

    @Test
    fun anUploadThatWasCutShort_isResumedByTheNextPass() {
        val sessions = UploadSessions()
        val source = file("%PDF1 0123456789")
        drive.dropAfter(4)
        val dropped = drive.intercept
        // Drops the first upload and everything after it, until the network is back.
        drive.intercept = { exchange, request ->
            dropped(exchange, request) || (request.method == "PUT").also { if (it) exchange.close() }
        }
        assertFails<IOException> { drive.client(authorizer, sessions = sessions).upload(null, "proj_1", pdfOf(source)) }
        drive.intercept = { _, _ -> false }
        drive.requests.clear()
        runBlocking { drive.client(authorizer, sessions = sessions).upload(null, "proj_1", pdfOf(source)) }
        assertEquals(0, drive.count("POST", "/upload/"))
        assertEquals(source.readText(), drive.files.values.single().bytes.decodeToString())
    }

    @Test
    fun an401_clearsTheTokenOnce_andTriesAgain() = runBlocking {
        drive.put("a.pdf", "a")
        drive.intercept = { exchange, request ->
            (request.header("Authorization") == "Bearer token-1").also { if (it) drive.error(exchange, 401, "authError") }
        }
        assertEquals(1, drive.client(authorizer).list().size)
        assertEquals(listOf("token-1"), authorizer.cleared)
    }

    @Test
    fun an401DuringTheTransfer_isRecoveredToo() = runBlocking {
        drive.intercept = { exchange, request ->
            (request.method == "PUT" && request.header("Authorization") == "Bearer token-1")
                .also { if (it) drive.error(exchange, 401, "authError") }
        }
        drive.client(authorizer).upload(null, "proj_1", pdfOf(file()))
        assertEquals(1, drive.files.size)
        assertEquals(listOf("token-1"), authorizer.cleared)
    }

    @Test
    fun an401ThatStays_meansPermissionIsNeeded_afterOneRetry() {
        drive.intercept = { exchange, _ -> drive.error(exchange, 401, "authError"); true }
        assertFails<DrivePermissionException> { drive.client(authorizer).list() }
        assertEquals(2, drive.requests.size)
        assertEquals(1, authorizer.cleared.size)
        authorizer.cleared.clear()
        assertFails<DrivePermissionException> { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
        assertEquals(1, authorizer.cleared.size)
    }

    @Test
    fun a403_isToldApartByItsReason() {
        fun <T> failure(code: Int, reason: String, check: (Throwable) -> T): T {
            drive.intercept = { exchange, _ -> drive.error(exchange, code, reason); true }
            return check(assertFails<DriveException> { drive.client(authorizer).list() })
        }
        failure(403, "storageQuotaExceeded") { assertTrue(it is DriveFullException) }
        failure(403, "insufficientPermissions") { assertTrue(it is DrivePermissionException) }
        failure(403, "userRateLimitExceeded") { assertTrue(it.isTransient()) }
        failure(429, "rateLimitExceeded") { assertTrue(it.isTransient()) }
        failure(500, "backendError") { assertTrue(it.isTransient()) }
        failure(403, "accessNotConfigured") { assertTrue(it is DriveRejectedException && !it.isTransient()) }
        failure(404, "notFound") { assertTrue(it is DriveNotFoundException) }
    }

    @Test
    fun aFullDrive_andARateLimit_endTheUploadAtOnce() {
        drive.intercept = { exchange, request ->
            (request.method == "PUT").also { if (it) drive.error(exchange, 403, "storageQuotaExceeded") }
        }
        assertFails<DriveFullException> { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
        assertEquals(1, drive.count("PUT", "/upload/"))
        drive.intercept = { exchange, request ->
            (request.method == "PUT").also { if (it) drive.error(exchange, 429, "rateLimitExceeded") }
        }
        assertFails<DriveTransientException> { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
        assertEquals(2, drive.count("PUT", "/upload/"))
    }

    @Test
    fun anUploadThatArrivedDifferent_doesNotCount() {
        drive.damage = { it.reversedArray() }
        assertFails<DriveChecksumException> { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
        drive.damage = { it.dropLast(1).toByteArray() }
        assertFails<DriveChecksumException> { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
    }

    @Test
    fun download_isExact() = runBlocking {
        drive.put("a.pdf", "%PDF1 exact")
        val target = File(folder.root, "out")
        val client = drive.client(authorizer)
        client.download(client.list().single(), target)
        assertEquals("%PDF1 exact", target.readText())
    }

    @Test
    fun aTruncatedDownload_isANetworkError_andLeavesNothing() {
        drive.put("a.pdf", "%PDF1 exact")
        val client = drive.client(authorizer)
        val listed = runBlocking { client.list().single() }
        drive.intercept = { exchange, _ ->
            exchange.sendResponseHeaders(200, 11)
            exchange.responseBody.write("%PDF1".toByteArray())
            exchange.responseBody.flush()
            runCatching { exchange.close() }
            true
        }
        val target = File(folder.root, "out")
        assertTrue(assertFails<IOException> { client.download(listed, target) }.isTransient())
        assertFalse(target.exists())
    }

    @Test
    fun aDownloadWithTheWrongHash_isRefused() {
        drive.put("a.pdf", "%PDF1 exact", sha = "0".repeat(64))
        drive.put("b.pdf", "%PDF1 none", sha = null)
        val client = drive.client(authorizer)
        val target = File(folder.root, "out")
        assertFails<DriveChecksumException> { client.download(client.list("a.pdf").single(), target) }
        assertFalse(target.exists())
        // Without our own hash, Drive's checksum decides.
        runBlocking { client.download(client.list("b.pdf").single(), target) }
        assertEquals("%PDF1 none", target.readText())
    }

    @Test
    fun delete_ofAFileThatIsGone_isDone() = runBlocking {
        val file = drive.put("a.pdf", "a")
        drive.client(authorizer).delete(file.id)
        drive.client(authorizer).delete(file.id)
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun cancelling_endsATransferInProgress() = runBlocking {
        drive.intercept = { _, request ->
            if (request.method == "PUT") Thread.sleep(8_000)
            false
        }
        val upload = async(Dispatchers.IO) { drive.client(authorizer).upload(null, "proj_1", pdfOf(file())) }
        withTimeout(5_000) { while (drive.count("PUT", "/upload/") == 0) delay(20) }
        withTimeout(3_000) {
            upload.cancel()
            try {
                upload.await()
                fail()
            } catch (e: CancellationException) {
                // Expected.
            }
        }
    }

    @Test
    fun nothingPrivate_isLogged() = runBlocking {
        ShadowLog.clear()
        drive.intercept = { exchange, _ -> drive.error(exchange, 403, "accessNotConfigured"); true }
        val error = assertFails<DriveException> { drive.client(authorizer).list() }
        val texts = ShadowLog.getLogs().mapNotNull { it.msg } + error.toString() + DriveAccount("alice", "alice@example.com").toString()
        for (text in texts) {
            assertFalse(text, "token-1" in text || "alice@" in text || "https://" in text)
        }
    }
}

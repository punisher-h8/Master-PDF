package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.data.PdfRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket

/** An address the user typed, tried against a real HTTPS server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowOpenNetwork::class])
class PcManualAddressTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val server = TestHttpsServer()
    private lateinit var database: FolioDatabase
    private lateinit var engine: PcSyncEngine

    private val saved = server.link().copy(port = 53317, lastHost = "192.168.1.5")

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        val dao = database.pdfDao()
        val repository = PdfRepository(context, dao, database.syncDao(), database.driveBackupDao())
        engine = PcSyncEngine(
            context, repository, dao, database.syncDao(), prefs,
            clientFactory = { _, _ -> FakePc() },
            findEndpoint = { _, _ -> null },
            content = PcSyncContent(context, repository, dao)
        )
        addWifiNetwork(context)
        answer(200)
        link(saved)
    }

    @After
    fun tearDown() {
        runBlocking { prefs.setPcLink(null) }
        database.close()
        server.close()
    }

    private fun answer(status: Int) {
        server.handler = { exchange, _ -> exchange.reply(status) }
    }

    private fun link(link: PcLink?) = runBlocking { prefs.setPcLink(link) }

    private fun stored() = runBlocking { prefs.pcLinkFlow.first() }

    private fun use(port: Int = server.port) = runBlocking { engine.useAddress(PcAddress("127.0.0.1", port)) }

    private fun closedPort() = ServerSocket(0).use { it.localPort }

    @Test
    fun thePairedPc_isSavedAsTheLastEndpoint() {
        assertEquals(AddressResult.SAVED, use())
        assertEquals(saved.copy(lastHost = "127.0.0.1", port = server.port), stored())
        assertEquals("/v1/status", server.requests.single().path)
        assertEquals("Bearer test-token", server.requests.single().header("Authorization"))
    }

    @Test
    fun aDifferentCertificate_changesNothing_andGetsNoToken() {
        val other = saved.copy(fingerprintHex = "0".repeat(64))
        link(other)
        assertEquals(AddressResult.OTHER_DEVICE, use())
        assertEquals(other, stored())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun nothingThere_changesNothing() {
        assertEquals(AddressResult.NO_ANSWER, use(closedPort()))
        assertEquals(saved, stored())
        answer(500)
        assertEquals(AddressResult.NO_ANSWER, use())
        assertEquals(saved, stored())
    }

    @Test
    fun thePairedPcThatRemovedThisPhone_isSavedAndNoted() {
        answer(401)
        assertEquals(AddressResult.REVOKED, use())
        assertEquals(saved.copy(lastHost = "127.0.0.1", port = server.port, revoked = true), stored())
    }

    @Test
    fun aTypedAddress_survivesALaterSearchThatFindsNothing() {
        link(saved.copy(qrHosts = emptyList()))
        assertEquals(AddressResult.SAVED, use())
        val typed = stored()!!
        assertEquals("127.0.0.1", typed.lastHost)
        answer(500)
        assertNull(runBlocking { PcDiscovery.findReachableEndpoint(context, typed, deadlineMs = 8_000) })
        assertEquals(typed, stored())
    }

    @Test
    fun withoutWifi_orWithoutALink_nothingIsTried() {
        noNetwork(context)
        assertEquals(AddressResult.NO_WIFI, use())
        addWifiNetwork(context)
        link(null)
        assertEquals(AddressResult.NO_ANSWER, use())
        assertNull(stored())
        assertTrue(server.requests.isEmpty())
    }
}

/** Which port of a typed address wins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcManualAddressPortsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val tried = mutableListOf<Pair<Int, Boolean>>()
    private val link = PcLink("Desk", "a".repeat(64), "token", 53320, emptyList(), null, enabled = true, pairedAt = 1L)

    private fun use(
        address: PcAddress,
        limitMs: Long = 20_000,
        at: suspend (Int) -> PcProbe
    ): AddressResult = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
        try {
            val dao = database.pdfDao()
            val repository = PdfRepository(context, dao, database.syncDao(), database.driveBackupDao())
            prefs.setPcLink(link)
            PcSyncEngine(
                context, repository, dao, database.syncDao(), prefs,
                clientFactory = { _, _ -> FakePc() },
                findEndpoint = { _, _ -> null },
                content = PcSyncContent(context, repository, dao),
                probe = { _, endpoint, quick -> tried.add(endpoint.port to quick); at(endpoint.port) },
                addressLimitMs = limitMs
            ).useAddress(address)
        } finally {
            database.close()
        }
    }

    @After
    fun tearDown() = runBlocking { prefs.setPcLink(null) }

    @Test
    fun theSearchStopsAtThePairedPc_evenPastAnotherDevice() {
        addWifiNetwork(context)
        val result = use(PcAddress("192.168.1.9", null)) {
            when (it) {
                53317 -> PcProbe.OTHER_DEVICE
                53319 -> PcProbe.PAIRED
                else -> PcProbe.NO_ANSWER
            }
        }
        assertEquals(AddressResult.SAVED, result)
        assertEquals(listOf(53320 to false, 53317 to true, 53318 to true, 53319 to true), tried)
        assertEquals(53319, runBlocking { prefs.pcLinkFlow.first() }!!.port)
    }

    @Test
    fun theSearchGivesUpAfterItsLimit() {
        addWifiNetwork(context)
        val result = use(PcAddress("192.168.1.9", null), limitMs = 300) {
            if (it == 53320) PcProbe.OTHER_DEVICE else { delay(5_000); PcProbe.PAIRED }
        }
        assertEquals(AddressResult.OTHER_DEVICE, result)
        assertEquals(2, tried.size)
        assertNull(runBlocking { prefs.pcLinkFlow.first() }!!.lastHost)
    }

    @Test
    fun anotherDeviceAndNothingElse_isReportedAsSuch() {
        addWifiNetwork(context)
        assertEquals(AddressResult.OTHER_DEVICE, use(PcAddress("192.168.1.9", null)) {
            if (it == 53318) PcProbe.OTHER_DEVICE else PcProbe.NO_ANSWER
        })
        assertEquals(11, tried.size)
    }
}

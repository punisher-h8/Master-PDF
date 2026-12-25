package com.example.sync

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The real wiring of MainActivity, but for the activity: hook, waiter, client, TLS, request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowOpenNetwork::class])
class PcQuickArrivalWiringTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val server = TestHttpsServer()

    @After
    fun tearDown() {
        PcPassRunner.shared.cancel()
        runBlocking { prefs.setPcLink(null) }
        server.close()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < end) { "Timed out: $what; saw ${server.requests.map { it.path }}" }
            Thread.sleep(20)
        }
    }

    @Test
    fun aLinkedPcOnWifi_getsAChangesRequestFromTheForeground() {
        addWifiNetwork(context)
        server.handler = { exchange, request ->
            if (request.path.startsWith("/v1/changes")) exchange.reply(200, """{"version":5}""") else exchange.reply(404)
        }
        runBlocking { prefs.setPcLink(server.link().copy(lastHost = "127.0.0.1")) }
        val waiter = PcChangeWaiter.create(context)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.waitWhileStarted { waiter.run() } }
            waitFor("a changes request") { server.requests.any { it.path.startsWith("/v1/changes") } }
            assertTrue(server.requests.first { it.path.startsWith("/v1/changes") }.header("Authorization") == "Bearer test-token")
        }
    }

    private fun changes() = server.requests.filter { it.path.startsWith("/v1/changes") }

    @Test
    fun aChangeWhileHeld_runsAPass_throughTheRealPath() {
        addWifiNetwork(context)
        val release = java.util.concurrent.CountDownLatch(1)
        server.handler = { exchange, request ->
            when {
                request.path == "/v1/changes" -> exchange.reply(200, """{"version":5}""")
                request.path == "/v1/changes?since=5" -> {
                    release.await(20, java.util.concurrent.TimeUnit.SECONDS)
                    exchange.reply(200, """{"version":6}""")
                }
                request.path == "/v1/status" -> exchange.reply(200, "{}")
                request.path.startsWith("/v1/files?origin=pc") -> exchange.reply(200, "[]")
                else -> exchange.reply(404)
            }
        }
        runBlocking { prefs.setPcLink(server.link().copy(lastHost = "127.0.0.1")) }
        val waiter = PcChangeWaiter.create(context)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.waitWhileStarted { waiter.run() } }
            // The first answer runs a pass, which lists the PC's files; then the request is held.
            waitFor("the first pass") { server.requests.count { it.path.startsWith("/v1/files?origin=pc") } == 1 }
            waitFor("a held request") { changes().any { it.path == "/v1/changes?since=5" } }
            release.countDown()
            waitFor("the pass for the change") { server.requests.count { it.path.startsWith("/v1/files?origin=pc") } == 2 }
        }
    }

    @Test
    fun aPcThatWasOlderAtFirst_isAskedAgainOnTheNextReturnToTheApp() {
        addWifiNetwork(context)
        var older = true
        server.handler = { exchange, request ->
            if (request.path.startsWith("/v1/changes") && !older) {
                exchange.reply(200, """{"version":5}""")
            } else {
                exchange.reply(404)
            }
        }
        runBlocking { prefs.setPcLink(server.link().copy(lastHost = "127.0.0.1")) }
        val waiter = PcChangeWaiter.create(context)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.waitWhileStarted { waiter.run() } }
            waitFor("the first request") { changes().size == 1 }
            older = false
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            shadowOf(Looper.getMainLooper()).idle()
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            waitFor("a request after the return") { changes().size >= 2 }
        }
    }
}

package com.example.sync

import com.example.data.PcLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PcChangeWaiterTest {

    private val link = PcLink(
        "Desk", "a".repeat(64), "token", 53317, emptyList(), "192.168.1.5", enabled = true, pairedAt = 1L
    )
    private val links = MutableStateFlow<PcLink?>(link)
    private var lan = true
    private var passes = 0
    private val revoked = mutableListOf<String>()
    private var found: PcEndpoint? = PcEndpoint("192.168.1.5", 53317)
    private var searches = 0

    /** A request as the PC got it, waiting for the test to answer it. */
    private class Asked(val token: String, val endpoint: PcEndpoint, val since: Long?, val at: Long) {
        val answer = CompletableDeferred<ChangesAnswer>()
        var cancelled = false
    }

    private val asked = mutableListOf<Asked>()

    private fun TestScope.waiter() = PcChangeWaiter(
        links = links,
        client = { with, endpoint ->
            PcChangesApi { since ->
                val request = Asked(with.deviceToken, endpoint, since, currentTime)
                asked.add(request)
                try {
                    request.answer.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    request.cancelled = true
                    throw e
                }
            }
        },
        findEndpoint = { searches++; found },
        onLan = { lan },
        onChanged = { passes++ },
        onRevoked = { revoked.add(it) },
        now = { currentTime }
    )

    private fun TestScope.start(waiter: PcChangeWaiter = waiter()): Job {
        val job = backgroundScope.launch { waiter.run() }
        runCurrent()
        return job
    }

    /** Answers the request that is waiting, as the PC would after holding it for [after] ms. */
    private fun TestScope.answer(version: Long, after: Long = 25_000) = reply(ChangesAnswer.Version(version), after)

    private fun TestScope.reply(answer: ChangesAnswer, after: Long = 25_000) {
        advanceTimeBy(after)
        asked.last().answer.complete(answer)
        runCurrent()
    }

    private fun TestScope.fail(after: Long = 0) {
        advanceTimeBy(after)
        asked.last().answer.completeExceptionally(IOException("away"))
        runCurrent()
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun theFirstAnswerIsOnlyNoted_andAChangeRunsOnePass() = runTest {
        start()
        assertEquals(null, asked.single().since)
        answer(100, after = 0)
        assertEquals(0, passes)
        assertEquals(100L, asked.last().since)
        answer(101)
        assertEquals(1, passes)
        assertEquals(101L, asked.last().since)
        assertEquals(3, asked.size)
    }

    @Test
    fun anUnchangedVersion_runsNoPass() = runTest {
        start()
        answer(100, after = 0)
        repeat(5) { answer(100) }
        assertEquals(0, passes)
        assertEquals(7, asked.size)
    }

    @Test
    fun aServerThatAnswersAtOnceWithNothingNew_isNotPolledInALoop() = runTest {
        start()
        answer(100, after = 0)
        answer(100, after = 0)
        assertEquals(2, asked.size)
        wait(1_999)
        assertEquals(2, asked.size)
        wait(1)
        assertEquals(3, asked.size)
        answer(100, after = 0)
        wait(3_999)
        assertEquals(3, asked.size)
        wait(1)
        assertEquals(4, asked.size)
    }

    @Test
    fun inTheBackgroundTheRequestEndsAtOnce_andComingBackSeesWhatChanged() = runTest {
        val waiter = waiter()
        val job = start(waiter)
        answer(100, after = 0)
        job.cancel()
        runCurrent()
        assertTrue(asked.last().cancelled)
        wait(10 * 60_000)
        assertEquals(2, asked.size)

        start(waiter)
        assertEquals(100L, asked.last().since)
        answer(105, after = 0)
        assertEquals(1, passes)
    }

    @Test
    fun aNewProcess_startsWithoutAVersion() = runTest {
        val job = start()
        answer(100, after = 0)
        job.cancel()
        start()
        assertEquals(null, asked.last().since)
    }

    @Test
    fun twoStarts_waitOnlyOnce() = runTest {
        val waiter = waiter()
        val first = start(waiter)
        start(waiter)
        assertEquals(1, asked.size)
        first.cancel()
        runCurrent()
        assertEquals(2, asked.size)
    }

    @Test
    fun notFound_turnsItOffUntilTheNextLink() = runTest {
        val waiter = waiter()
        val job = start(waiter)
        reply(ChangesAnswer.NotSupported, after = 0)
        wait(10 * 60_000)
        assertEquals(1, asked.size)
        // Nor after coming back, at another address, or switched off and on.
        job.cancel()
        start(waiter)
        links.value = link.copy(lastHost = "192.168.1.9")
        runCurrent()
        links.value = link.copy(enabled = false)
        runCurrent()
        links.value = link
        runCurrent()
        assertEquals(1, asked.size)

        links.value = link.copy(deviceToken = "second", pairedAt = 2L)
        runCurrent()
        assertEquals("second", asked.last().token)
        assertEquals(2, asked.size)
    }

    @Test
    fun errors_backOffFromTwoSecondsToAMinute_andAnAnswerResetsTheWait() = runTest {
        start()
        for (wait in listOf(2_000L, 4_000, 8_000, 16_000, 32_000, 60_000, 60_000)) {
            val before = asked.size
            fail()
            wait(wait - 1)
            assertEquals("waiting $wait", before, asked.size)
            wait(1)
            assertEquals("waited $wait", before + 1, asked.size)
        }
        answer(100, after = 0)
        fail()
        wait(2_000)
        assertEquals(100L, asked.last().since)
        answer(101, after = 0)
        assertEquals(1, passes)
    }

    @Test
    fun afterAnError_thePcIsLookedForAgain() = runTest {
        start()
        assertEquals(0, searches)
        found = PcEndpoint("192.168.1.5", 53318)
        fail()
        wait(2_000)
        assertEquals(1, searches)
        assertEquals(53318, asked.last().endpoint.port)

        found = null
        fail()
        val before = asked.size
        wait(4_000)
        assertEquals(2, searches)
        assertEquals(before, asked.size)
    }

    @Test
    fun aLinkThatNeverHadAnAddress_isLookedFor() = runTest {
        links.value = link.copy(lastHost = null)
        start()
        assertEquals(1, searches)
        assertEquals(found, asked.single().endpoint)
    }

    @Test
    fun withoutWifi_nothingIsAsked() = runTest {
        lan = false
        start()
        wait(5 * 60_000)
        assertTrue(asked.isEmpty())
        assertEquals(0, searches)
        lan = true
        wait(60_000)
        assertEquals(1, asked.size)
    }

    @Test
    fun aNewLink_endsTheRequestAtOnce_andForgetsTheVersion() = runTest {
        start()
        answer(100, after = 0)
        val waiting = asked.last()
        links.value = link.copy(deviceToken = "second", pairedAt = 2L)
        runCurrent()
        assertTrue(waiting.cancelled)
        assertEquals("second", asked.last().token)
        assertEquals(null, asked.last().since)
    }

    @Test
    fun anotherAddressForTheSamePc_isUsedAtOnce_keepingTheVersion() = runTest {
        start()
        answer(100, after = 0)
        val waiting = asked.last()
        links.value = link.copy(lastHost = "192.168.1.9", port = 53320)
        runCurrent()
        assertTrue(waiting.cancelled)
        assertEquals(PcEndpoint("192.168.1.9", 53320), asked.last().endpoint)
        assertEquals(100L, asked.last().since)
    }

    @Test
    fun aChangeToSomethingElseInTheLink_leavesTheRequestWaiting() = runTest {
        start()
        links.value = link.copy(pcName = "Renamed")
        runCurrent()
        assertEquals(1, asked.size)
        assertTrue(!asked.single().cancelled)
    }

    @Test
    fun switchedOffRevokedOrUnlinked_nothingWaits_andNoOldVersionIsUsedAfterwards() = runTest {
        start()
        for (off in listOf(link.copy(enabled = false), link.copy(revoked = true), null)) {
            answer(100, after = 0)
            val waiting = asked.last()
            val before = asked.size
            links.value = off
            runCurrent()
            assertTrue(waiting.cancelled)
            wait(5 * 60_000)
            assertEquals(before, asked.size)
            links.value = link
            runCurrent()
            assertEquals(null, asked.last().since)
        }
    }

    @Test
    fun aRefusedToken_isReported_andNothingMoreIsAsked() = runTest {
        start()
        reply(ChangesAnswer.Unauthorized, after = 0)
        assertEquals(listOf("token"), revoked)
        wait(5 * 60_000)
        assertEquals(1, asked.size)
    }
}

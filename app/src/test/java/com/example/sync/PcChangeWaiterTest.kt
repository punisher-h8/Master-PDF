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
    private val lan = MutableStateFlow<Any?>("wifi")
    private var passes = 0
    private var reached = true
    private var pass: suspend () -> Boolean = { reached }
    private var backgrounds = 0
    private val revoked = mutableListOf<String>()
    private var found: PcEndpoint? = PcEndpoint("192.168.1.5", 53317)
    private var searches = 0
    private var search: suspend () -> PcEndpoint? = { found }

    /** A request as the PC got it, waiting for the test to answer it. */
    private class Asked(val token: String, val endpoint: PcEndpoint, val since: Long?, val at: Long) {
        val answer = CompletableDeferred<ChangesAnswer>()
        var cancelled = false
    }

    private val asked = mutableListOf<Asked>()
    private val logs = mutableListOf<String>()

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
        findEndpoint = { searches++; search() },
        lan = lan,
        onChanged = { passes++; pass() },
        onRevoked = { revoked.add(it) },
        onBackground = { backgrounds++ },
        now = { currentTime },
        log = { logs.add(it) }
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
    fun anOlderPcIsAskedAgainAtEachReturnToTheApp_notOnlyAtTheNextProcess() = runTest {
        val waiter = waiter()
        val job = start(waiter)
        reply(ChangesAnswer.NotSupported, after = 0)
        wait(10 * 60_000)
        assertEquals(1, asked.size)
        job.cancel()
        runCurrent()

        // The program on the computer was updated meanwhile.
        start(waiter)
        assertEquals(2, asked.size)
        assertEquals(null, asked.last().since)
    }

    @Test
    fun everyStateChangeIsLogged_withoutAnythingPrivate() = runTest {
        val job = start()
        answer(100, after = 5)
        fail(after = 30)
        wait(2_000)
        reply(ChangesAnswer.NotSupported, after = 0)
        job.cancel()
        runCurrent()
        val all = logs.joinToString("\n")
        for (expected in listOf(
            "started", "network up", "asking since=none", "answered changed after 5 ms", "pass started",
            "pass finished complete=true", "asking since=set", "failed IOException", "backing off 2000 ms",
            "not supported", "stopped"
        )) assertTrue("$expected in:\n$all", logs.any { it == expected })
        for (secret in listOf("token", "192.168", "53317", "Desk")) assertTrue(secret, !all.contains(secret))
    }

    @Test
    fun theFirstAnswerRunsAPass_andSoDoesEachChange() = runTest {
        start()
        assertEquals(null, asked.single().since)
        answer(100, after = 0)
        assertEquals(1, passes)
        assertEquals(100L, asked.last().since)
        answer(101)
        assertEquals(2, passes)
        assertEquals(101L, asked.last().since)
        assertEquals(3, asked.size)
    }

    @Test
    fun anUnchangedVersion_runsNoPass() = runTest {
        start()
        answer(100, after = 0)
        repeat(5) { answer(100) }
        assertEquals(1, passes)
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
        assertEquals(2, passes)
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
        start(waiter)
        reply(ChangesAnswer.NotSupported, after = 0)
        wait(10 * 60_000)
        assertEquals(1, asked.size)
        // Nor at another address, or switched off and on.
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
    fun aSearchIsLogged_andACancelledWaitSaysSo() = runTest {
        start()
        fail()
        wait(2_000)
        links.value = link.copy(deviceToken = "second", pairedAt = 2L)
        runCurrent()
        assertTrue(logs.contains("searching"))
        assertTrue(logs.contains("cancelled"))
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
        assertEquals(2, passes)
    }

    @Test
    fun aVersionIsRecordedOnlyOnceThePassReachedThePc() = runTest {
        start()
        answer(100, after = 0)
        reached = false
        answer(101)
        assertEquals(2, passes)
        for (wait in listOf(2_000L, 4_000, 8_000)) {
            val before = asked.size
            wait(wait - 1)
            assertEquals("waiting $wait", before, asked.size)
            wait(1)
            assertEquals(before + 1, asked.size)
            // Still the old version, which the PC answers at once.
            assertEquals(100L, asked.last().since)
            answer(101, after = 0)
        }
        reached = true
        wait(16_000)
        answer(101, after = 0)
        assertEquals(101L, asked.last().since)
        assertEquals(6, passes)
    }

    @Test
    fun aFailedFirstPass_leavesNoVersion_andIsNotALoop() = runTest {
        reached = false
        start()
        answer(100, after = 0)
        assertEquals(1, asked.size)
        wait(2_000)
        assertEquals(null, asked.last().since)
    }

    @Test
    fun goingToTheBackground_isReported_butAnotherAddressIsNot() = runTest {
        val job = start()
        links.value = link.copy(lastHost = "192.168.1.9")
        runCurrent()
        assertEquals(0, backgrounds)
        job.cancel()
        runCurrent()
        assertEquals(1, backgrounds)
    }

    @Test
    fun aPassInProgress_outlivesAnotherAddressAndTheBackground() = runTest {
        val runner = PcPassRunner(backgroundScope) {}
        val release = CompletableDeferred<Unit>()
        var finished = 0
        pass = { runner.request { release.await(); finished++; true }.await() }
        val job = start()
        answer(100, after = 0)
        links.value = link.copy(lastHost = "192.168.1.9")
        runCurrent()
        job.cancel()
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(1, finished)
    }

    @Test
    fun theFirstFailureLooksForThePc_thenOnlyTheSavedAddressForFiveMinutes() = runTest {
        start()
        fail()
        wait(2_000)
        assertEquals(1, searches)
        // Retries go to the saved address alone.
        var elapsed = 2_000L
        var step = 4_000L
        while (elapsed + step < 300_000) {
            fail()
            wait(step)
            elapsed += step
            step = minOf(step * 2, 60_000)
        }
        assertEquals(1, searches)
        fail()
        wait(60_000)
        fail()
        wait(60_000)
        assertEquals(2, searches)
    }

    @Test
    fun aNewRunOfFailures_looksForThePcAgain() = runTest {
        start()
        fail()
        wait(2_000)
        answer(100, after = 0)
        fail()
        wait(2_000)
        assertEquals(2, searches)
    }

    @Test
    fun anotherNetwork_looksForThePcAgain() = runTest {
        start()
        fail()
        wait(2_000)
        fail()
        lan.value = "other wifi"
        runCurrent()
        fail()
        wait(2_000)
        assertEquals(2, searches)
    }

    @Test
    fun aSearchInterruptedByLeavingTheApp_isRepeatedOnReturn() = runTest {
        search = { awaitCancellation() }
        val waiter = waiter()
        val job = start(waiter)
        fail()
        wait(2_000)
        assertEquals(1, searches)
        job.cancel()
        runCurrent()

        search = { found }
        start(waiter)
        fail()
        wait(2_000)
        assertEquals(2, searches)
    }

    @Test
    fun whatTheSearchFinds_isUsed() = runTest {
        start()
        found = PcEndpoint("192.168.1.5", 53318)
        fail()
        wait(2_000)
        assertEquals(53318, asked.last().endpoint.port)
    }

    @Test
    fun aLinkThatNeverHadAnAddress_isLookedFor() = runTest {
        links.value = link.copy(lastHost = null)
        start()
        assertEquals(1, searches)
        assertEquals(found, asked.single().endpoint)
    }

    @Test
    fun withoutWifi_nothingIsAsked_andItsReturnIsUsedAtOnce() = runTest {
        start()
        fail()
        wait(2_000)
        fail()
        lan.value = null
        runCurrent()
        val before = asked.size
        wait(10 * 60_000)
        assertEquals(before, asked.size)
        lan.value = "wifi"
        runCurrent()
        assertEquals(before + 1, asked.size)
        // With the shortest wait again.
        fail()
        wait(2_000)
        assertEquals(before + 2, asked.size)
    }

    @Test
    fun losingWifi_endsTheRequest() = runTest {
        start()
        lan.value = null
        runCurrent()
        assertTrue(asked.single().cancelled)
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

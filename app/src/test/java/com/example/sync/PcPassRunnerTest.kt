package com.example.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcPassRunnerTest {

    private val gates = mutableListOf<CompletableDeferred<Boolean>>()

    private val pass: suspend () -> Boolean = {
        val gate = CompletableDeferred<Boolean>()
        gates.add(gate)
        gate.await()
    }

    @Test
    fun aBurst_isOneRunningAndOneWaitingPass() = runTest {
        val runner = PcPassRunner(backgroundScope)
        val first = runner.request(pass)
        runCurrent()
        val later = List(10) { runner.request(pass) }
        runCurrent()
        assertEquals(1, gates.size)
        gates[0].complete(true)
        runCurrent()
        assertTrue(first.await())
        assertEquals(2, gates.size)
        assertFalse(later.any { it.isCompleted })
        gates[1].complete(false)
        runCurrent()
        assertEquals(List(10) { false }, later.map { it.await() })
        assertEquals(2, gates.size)
    }

    @Test
    fun aPassThatThrows_didNotReachThePc_andTheNextOneRuns() = runTest {
        val runner = PcPassRunner(backgroundScope)
        val failed = runner.request { throw IOException("away") }
        runCurrent()
        assertTrue(failed.isCompleted)
        assertFalse(failed.await())
        val next = runner.request { true }
        runCurrent()
        assertTrue(next.isCompleted && next.await())
    }

    @Test
    fun aPassSaysWhenItStartsAndEnds() = runTest {
        val logs = mutableListOf<String>()
        val runner = PcPassRunner(backgroundScope) { logs.add(it) }
        runner.request { true }
        runCurrent()
        runner.request { throw IOException("x") }
        runCurrent()
        assertEquals(listOf("pass started", "pass ended reached=true", "pass started", "pass ended reached=false"), logs)
    }

    @Test
    fun anErrorInAPass_isContained_andTheNextOneRuns() = runTest {
        val runner = PcPassRunner(backgroundScope)
        val failed = runner.request { throw StackOverflowError() }
        runCurrent()
        assertTrue(failed.isCompleted)
        assertFalse(failed.await())
        val next = runner.request { true }
        runCurrent()
        assertTrue(next.isCompleted && next.await())
    }

    @Test
    fun aWaitingPassCanBeDropped_andTheRunningOneGoesOn() = runTest {
        val runner = PcPassRunner(backgroundScope)
        val running = runner.request(pass)
        runCurrent()
        val waiting = runner.request(pass)
        runner.dropWaiting()
        assertTrue(waiting.isCompleted)
        gates[0].complete(true)
        runCurrent()
        assertTrue(running.await())
        assertEquals(1, gates.size)
    }

    @Test
    fun cancel_endsTheRunningPass_andDropsTheWaitingOne() = runTest {
        val runner = PcPassRunner(backgroundScope)
        var ended = false
        val running = runner.request {
            try {
                awaitCancellation()
            } finally {
                ended = true
            }
        }
        runCurrent()
        val waiting = runner.request(pass)
        runner.cancel()
        runCurrent()
        assertTrue(ended)
        assertTrue(running.isCompleted && waiting.isCompleted)
        assertTrue(gates.isEmpty())
        // It can be used again.
        runner.request(pass)
        runCurrent()
        assertEquals(1, gates.size)
    }
}

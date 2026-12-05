package com.chatbuddy.data.voice

import com.chatbuddy.domain.model.AppResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TtsPlaybackRequestsTest {
    @Test
    fun stoppingPendingInitializationCancelsWaitWithoutOpeningGate() = runTest {
        val gate = AudioPlaybackGate({ 0L }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val request = requests.replace("pending")
        assertTrue(requests.cancel(request.id, CancellationException("stopped")))
        assertTrue(request.completion.isCancelled)
        assertFalse(request.beginPlayback())
        assertFalse(gate.isSuppressed())
        assertEquals(0L, gate.generation)
    }

    @Test
    fun stopWakesSuspendedPlaybackAndLeavesOnlyTail() = runTest {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val request = requests.replace("playing")
        assertTrue(request.beginPlayback())
        val waiting = launch { request.completion.await() }
        runCurrent()
        assertTrue(requests.cancel(request.id, CancellationException("stopped")))
        runCurrent()
        assertTrue(waiting.isCancelled)
        assertTrue(gate.isSuppressed())
        now = 300L
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun replacementRejectsOldCallbacksAndCancellation() = runTest {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val old = requests.replace("old")
        old.beginPlayback()
        val current = requests.replace("current")
        assertTrue(old.completion.isCancelled)
        assertTrue(current.beginPlayback())
        assertFalse(requests.complete(old.id, AppResult.Success(Unit)))
        assertFalse(requests.cancel(old.id, CancellationException("old cleanup")))
        assertFalse(old.complete(AppResult.Success(Unit)))
        now = 1_000L
        assertTrue(gate.isSuppressed())
        assertTrue(requests.isCurrent(current))
        assertTrue(requests.complete(current.id, AppResult.Success(Unit)))
        assertEquals(AppResult.Success(Unit), current.completion.await())
        assertFalse(requests.complete(current.id, AppResult.Error("late error")))
        now = 1_300L
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun queueFailureEndsGateOnceAndPreservesError() = runTest {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val request = requests.replace("queue")
        request.beginPlayback()
        val failure = AppResult.Error("queue failed")
        assertTrue(requests.complete(request.id, failure))
        assertFalse(requests.complete(request.id, AppResult.Success(Unit)))
        assertEquals(failure, request.completion.await())
        now = 300L
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun timeoutCleanupCannotCancelReplacement() = runTest {
        val gate = AudioPlaybackGate({ 0L }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val old = requests.replace("timeout")
        old.beginPlayback()
        assertNull(withTimeoutOrNull(10L) { old.completion.await() })
        val current = requests.replace("new")
        current.beginPlayback()
        assertFalse(requests.cancel(old.id, CancellationException("timeout cleanup")))
        assertTrue(requests.isCurrent(current))
        assertTrue(gate.isSuppressed())
        requests.cancel(current.id, CancellationException("test cleanup"))
    }

    @Test
    fun callbackThreadsSettleOnlyOnce() = runTest {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val requests = TtsPlaybackRequests(gate)
        val request = requests.replace("race")
        request.beginPlayback()
        val start = CountDownLatch(1)
        val wins = AtomicInteger()
        val done = thread {
            start.await()
            if (requests.complete(request.id, AppResult.Success(Unit))) wins.incrementAndGet()
        }
        val error = thread {
            start.await()
            if (requests.complete(request.id, AppResult.Error("synthesis failed"))) wins.incrementAndGet()
        }
        val stop = thread {
            start.await()
            if (requests.cancel(request.id, CancellationException("interrupted"))) wins.incrementAndGet()
        }
        start.countDown()
        listOf(done, error, stop).forEach { it.join(1_000L) }
        assertTrue(listOf(done, error, stop).none { it.isAlive })
        assertEquals(1, wins.get())
        assertTrue(request.completion.isCompleted)
        assertNull(requests.current)
        assertEquals(2L, gate.generation)
        now = 300L
        assertFalse(gate.isSuppressed())
    }
}

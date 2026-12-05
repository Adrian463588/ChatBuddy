package com.chatbuddy.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPlaybackGateTest {
    @Test
    fun playbackAndTailHaveObservableGenerations() {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300_000_000L)
        assertFalse(gate.isSuppressed())
        assertEquals(0L, gate.generation)

        val token = gate.begin()
        assertTrue(gate.isSuppressed())
        assertEquals(1L, gate.generation)

        gate.end(token)
        assertEquals(2L, gate.generation)
        now = 299_999_999L
        assertTrue(gate.isSuppressed())
        now = 300_000_000L
        assertFalse(gate.isSuppressed())
        assertEquals(3L, gate.generation)
        assertFalse(gate.isSuppressed())
        assertEquals(3L, gate.generation)
    }

    @Test
    fun staleAndDuplicateEndCannotOpenNewPlaybackOrExtendTail() {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val old = gate.begin()
        val current = gate.begin()
        gate.end(old)
        now = 1_000L
        assertTrue(gate.isSuppressed())
        assertEquals(current, gate.generation)

        gate.end(current)
        val endedGeneration = gate.generation
        now = 1_200L
        gate.end(current)
        gate.end(old)
        assertEquals(endedGeneration, gate.generation)
        now = 1_300L
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun replacementDuringTailStaysSuppressedUntilItsOwnEnd() {
        var now = 0L
        val gate = AudioPlaybackGate({ now }, 300L)
        val old = gate.begin()
        gate.end(old)
        now = 200L
        val current = gate.begin()
        now = 400L
        assertTrue(gate.isSuppressed())
        gate.end(old)
        assertTrue(gate.isSuppressed())
        gate.end(current)
        now = 700L
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun monotonicClockWrapDoesNotExpireTailEarly() {
        var now = Long.MAX_VALUE - 100L
        val gate = AudioPlaybackGate({ now }, 300L)
        gate.end(gate.begin())
        assertTrue(gate.isSuppressed())
        now += 299L
        assertTrue(gate.isSuppressed())
        now += 1L
        assertFalse(gate.isSuppressed())
    }
}

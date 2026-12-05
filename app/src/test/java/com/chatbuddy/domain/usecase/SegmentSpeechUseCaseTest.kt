package com.chatbuddy.domain.usecase

import org.junit.Assert.*
import org.junit.Test

class SegmentSpeechUseCaseTest {
    private val frame = ShortArray(512) { it.toShort() }

    @Test fun silenceAndBriefNoiseDoNotGenerateUtterances() {
        val segmenter = SegmentSpeechUseCase()
        repeat(10_000) { assertNull(segmenter.accept(frame, 0.01f)) }
        repeat(4) { segmenter.accept(frame, 0.9f) }
        repeat(60) { assertNull(segmenter.accept(frame, 0.01f)) }
        assertFalse(segmenter.isSpeaking)
        assertNull(segmenter.finish())
    }

    @Test fun normalMidSentencePausePreservesSpeechAndPreRoll() {
        val segmenter = SegmentSpeechUseCase()
        repeat(10) { segmenter.accept(ShortArray(512) { 1 }, 0.01f) }
        repeat(20) { segmenter.accept(ShortArray(512) { 2 }, 0.9f) }
        repeat(35) { assertNull(segmenter.accept(ShortArray(512) { 3 }, 0.1f)) }
        repeat(20) { segmenter.accept(ShortArray(512) { 4 }, 0.9f) }
        var final: SpeechSegment? = null
        repeat(50) { final = segmenter.accept(ShortArray(512) { 5 }, 0.1f) ?: final }
        assertNotNull(final)
        assertTrue(final!!.final)
        assertEquals(1.toShort(), final!!.samples.first())
        assertTrue(final!!.samples.contains(4))
        assertFalse(segmenter.isSpeaking)
    }

    @Test fun manualFinishPreservesTrailingSpeech() {
        val segmenter = SegmentSpeechUseCase()
        repeat(20) { segmenter.accept(frame, 0.9f) }
        assertTrue(segmenter.finish()!!.final)
        assertNull(segmenter.finish())
    }

    @Test fun longSpeechIsNonFinalWithOverlapAndBoundedWindows() {
        val segmenter = SegmentSpeechUseCase(maxWindowMs = 5_000)
        val windows = mutableListOf<SpeechSegment>()
        repeat(600) { segmenter.accept(frame, 0.9f)?.let(windows::add) }
        assertTrue(windows.isNotEmpty())
        assertTrue(windows.all { !it.final && it.samples.size <= 80_512 })
        assertTrue(segmenter.finish()!!.final)
    }

    @Test fun partialPcmReadsAreReassembledExactly() {
        val accumulator = PcmFrameAccumulator(4)
        val frames = mutableListOf<ShortArray>()
        accumulator.append(shortArrayOf(1, 2, 3), 3, frames::add)
        assertTrue(frames.isEmpty())
        accumulator.append(shortArrayOf(4, 5, 6, 7, 8), 5, frames::add)
        assertEquals(2, frames.size)
        assertArrayEquals(shortArrayOf(1, 2, 3, 4), frames[0])
        assertArrayEquals(shortArrayOf(5, 6, 7, 8), frames[1])
    }

    @Test fun overlapJoinDoesNotDeleteLegitimateTravelPhrases() {
        assertEquals("Where is the hotel? Sampai jumpa!", mergeTranscriptOverlap("Where is the hotel?", "the hotel? Sampai jumpa!"))
        assertEquals("I like music", mergeTranscriptOverlap("", "I like music"))
    }

    @Test fun languageDirectionIsNotForcedAlternationOrSpeakerIdentity() {
        assertEquals("id", resolveConversationDirection("in-ID", "en", "id")?.source)
        assertEquals("en", resolveConversationDirection("en-US", "en", "id")?.source)
        assertNull(resolveConversationDirection("ja", "en", "id"))
        assertNull(resolveConversationDirection(null, "en", "id"))
    }
}

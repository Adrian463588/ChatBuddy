package com.chatbuddy.domain.usecase

import java.util.ArrayDeque

data class SpeechSegment(val samples: ShortArray, val final: Boolean)

/** Stateful per recording session. Samples stay bounded; decoder work never runs here. */
class SegmentSpeechUseCase(
    private val endPauseMs: Int = 1_600,
    private val minSpeechMs: Int = 352,
    private val maxWindowMs: Int = 25_000
) {
    private val frames = ArrayDeque<ShortArray>()
    private var onsetFrames = 0
    private var voicedSamples = 0
    private var silentSamples = 0
    var isSpeaking: Boolean = false
        private set
    private var hasContinuation = false

    init {
        require(endPauseMs in 600..3_000)
        require(minSpeechMs in 96..1_000)
        require(maxWindowMs in 5_000..28_000)
    }

    fun accept(frame: ShortArray, probability: Float): SpeechSegment? {
        require(frame.size == FRAME_SAMPLES)
        require(probability.isFinite() && probability in 0f..1f)
        frames.addLast(frame)
        if (!isSpeaking) {
            while (frames.size > PRE_ROLL_FRAMES) frames.removeFirst()
            onsetFrames = if (probability >= START_THRESHOLD) onsetFrames + 1 else 0
            if (onsetFrames < ONSET_FRAMES) return null
            isSpeaking = true
            voicedSamples = onsetFrames * FRAME_SAMPLES
            silentSamples = 0
            return null
        }

        if (probability >= END_THRESHOLD) {
            voicedSamples += FRAME_SAMPLES
            silentSamples = 0
        } else {
            silentSamples += FRAME_SAMPLES
        }
        if (silentSamples >= samplesForMs(endPauseMs)) return finish()
        if (frames.size * FRAME_SAMPLES >= samplesForMs(maxWindowMs)) {
            if (voicedSamples < samplesForMs(minSpeechMs)) {
                reset()
                return null
            }
            // Long speech is a continuation, never a final translation halfway through a sentence.
            val segment = SpeechSegment(copyFrames(), final = false)
            while (frames.size > OVERLAP_FRAMES) frames.removeFirst()
            hasContinuation = true
            voicedSamples = frames.size * FRAME_SAMPLES
            return segment
        }
        return null
    }

    fun finish(): SpeechSegment? {
        val valid = isSpeaking && (hasContinuation || voicedSamples >= samplesForMs(minSpeechMs))
        // Keep a short tail for the recognizer, not the full endpoint waiting silence.
        val trimFrames = ((silentSamples - samplesForMs(TAIL_MS)).coerceAtLeast(0) / FRAME_SAMPLES)
        repeat(trimFrames.coerceAtMost((frames.size - 1).coerceAtLeast(0))) { frames.removeLast() }
        val segment = if (valid) SpeechSegment(copyFrames(), final = true) else null
        reset()
        return segment
    }

    fun preview(): ShortArray? = if (isSpeaking && voicedSamples >= samplesForMs(minSpeechMs)) {
        copyFrames()
    } else null

    fun reset() {
        frames.clear()
        onsetFrames = 0
        voicedSamples = 0
        silentSamples = 0
        isSpeaking = false
        hasContinuation = false
    }

    private fun copyFrames(): ShortArray = ShortArray(frames.size * FRAME_SAMPLES).also { output ->
        frames.forEachIndexed { index, frame -> frame.copyInto(output, index * FRAME_SAMPLES) }
    }

    private fun samplesForMs(milliseconds: Int): Int = SAMPLE_RATE * milliseconds / 1_000

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 512
        private const val PRE_ROLL_FRAMES = 10
        private const val OVERLAP_FRAMES = 32
        private const val ONSET_FRAMES = 3
        private const val START_THRESHOLD = 0.5f
        private const val END_THRESHOLD = 0.35f
        private const val TAIL_MS = 160
    }
}

/** Reassembles partial AudioRecord reads without letting an incomplete frame bypass VAD. */
class PcmFrameAccumulator(private val frameSize: Int = SegmentSpeechUseCase.FRAME_SAMPLES) {
    private val pending = ShortArray(frameSize)
    private var count = 0

    init { require(frameSize > 0) }

    fun append(samples: ShortArray, length: Int, consume: (ShortArray) -> Unit) {
        require(length in 0..samples.size)
        var offset = 0
        while (offset < length) {
            val copied = minOf(frameSize - count, length - offset)
            samples.copyInto(pending, count, offset, offset + copied)
            offset += copied
            count += copied
            if (count == frameSize) {
                consume(pending.copyOf())
                count = 0
            }
        }
    }

    fun reset() { count = 0 }
}

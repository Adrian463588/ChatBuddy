package com.chatbuddy.data.voice

import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** Shared playback isolation, including a short acoustic tail after playback stops. */
@Singleton
class AudioPlaybackGate internal constructor(
    private val nowNanos: () -> Long,
    private val tailNanos: Long
) {
    @Inject
    constructor() : this(System::nanoTime, 300_000_000L)

    private data class State(
        val generation: Long = 0L,
        val activeToken: Long? = null,
        val tailDeadlineNanos: Long? = null
    )

    private val state = AtomicReference(State())

    init {
        require(tailNanos >= 0L)
    }

    /** Changes at playback start, playback end, and the first observation of tail expiry. */
    val generation: Long
        get() = state.get().generation

    fun begin(): Long {
        while (true) {
            val previous = state.get()
            val token = previous.generation + 1L
            if (state.compareAndSet(previous, State(token, activeToken = token))) return token
        }
    }

    fun end(token: Long) {
        while (true) {
            val previous = state.get()
            if (previous.activeToken != token) return
            val next = State(
                generation = previous.generation + 1L,
                tailDeadlineNanos = nowNanos() + tailNanos
            )
            if (state.compareAndSet(previous, next)) return
        }
    }

    fun isSuppressed(): Boolean {
        while (true) {
            val current = state.get()
            if (current.activeToken != null) return true
            val deadline = current.tailDeadlineNanos ?: return false
            // Subtraction also handles System.nanoTime() wrapping around Long.MAX_VALUE.
            if (nowNanos() - deadline < 0L) return true
            if (state.compareAndSet(current, State(current.generation + 1L))) return false
        }
    }
}

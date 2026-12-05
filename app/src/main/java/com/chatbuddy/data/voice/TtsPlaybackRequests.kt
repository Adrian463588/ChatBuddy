package com.chatbuddy.data.voice

import com.chatbuddy.domain.model.AppResult
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

internal class TtsPlaybackRequest(
    val id: String,
    private val playbackGate: AudioPlaybackGate
) {
    val completion = CompletableDeferred<AppResult<Unit>>()
    private var terminal = false
    private var playbackToken: Long? = null

    val hasPlayback: Boolean
        get() = synchronized(this) { playbackToken != null }

    /** Called only after voice/focus preparation, immediately before the platform speak call. */
    fun beginPlayback(): Boolean = synchronized(this) {
        if (terminal || playbackToken != null) return@synchronized false
        playbackToken = playbackGate.begin()
        true
    }

    fun complete(result: AppResult<Unit>): Boolean = finish { completion.complete(result) }

    fun cancel(reason: CancellationException): Boolean = finish { completion.cancel(reason) }

    private inline fun finish(complete: () -> Unit): Boolean {
        val token = synchronized(this) {
            if (terminal) return false
            terminal = true
            playbackToken
        }
        token?.let(playbackGate::end)
        complete()
        return true
    }
}

/** One pending/playing request; callbacks never need the Android transition mutex. */
internal class TtsPlaybackRequests(private val playbackGate: AudioPlaybackGate) {
    private val active = AtomicReference<TtsPlaybackRequest?>(null)

    val current: TtsPlaybackRequest?
        get() = active.get()

    fun replace(id: String): TtsPlaybackRequest {
        val next = TtsPlaybackRequest(id, playbackGate)
        active.getAndSet(next)?.cancel(CancellationException("Offline TTS request was replaced"))
        return next
    }

    fun isCurrent(request: TtsPlaybackRequest): Boolean = active.get() === request

    fun complete(id: String?, result: AppResult<Unit>): Boolean {
        val request = take(id) ?: return false
        return request.complete(result)
    }

    fun cancel(id: String?, reason: CancellationException): Boolean {
        val request = take(id) ?: return false
        return request.cancel(reason)
    }

    private fun take(id: String?): TtsPlaybackRequest? {
        val request = active.get() ?: return null
        if (request.id != id || !active.compareAndSet(request, null)) return null
        return request
    }
}

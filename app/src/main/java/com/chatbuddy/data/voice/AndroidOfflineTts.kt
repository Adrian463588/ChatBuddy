package com.chatbuddy.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.chatbuddy.domain.model.AppResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared Android TTS owner. Stop/replacement cancels the waiting speak call; caller cancellation
 * propagates normally. Only onDone reports successful playback. No network voice fallback.
 */
@Singleton
class AndroidOfflineTts @Inject constructor(
    @ApplicationContext private val context: Context,
    playbackGate: AudioPlaybackGate
) {
    private class TtsFailure(message: String, cause: Throwable? = null) :
        RuntimeException(message, cause)

    private class EngineSlot {
        val status = CompletableDeferred<Int>()
        val ready = CompletableDeferred<TextToSpeech>()
        var engine: TextToSpeech? = null
        var initializationJob: Job? = null
        var disposed = false
    }

    private data class FocusLease(
        val requestId: String,
        val manager: AudioManager,
        val request: AudioFocusRequest
    )

    // Platform calls/ownership transitions run on Main; initialization and playback waits do not
    // hold this mutex. Binder callbacks only settle the thread-safe request/deferred.
    private val transitions = Mutex()
    private val ownerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requests = TtsPlaybackRequests(playbackGate)
    private var engineSlot: EngineSlot? = null
    private var focusLease: FocusLease? = null
    private var closed = false
    private val audioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    suspend fun readiness(languageTag: String): AppResult<Unit> = try {
        requireLanguage(languageTag)
        val engine = awaitEngine()
        withContext(Dispatchers.Main.immediate) {
            transitions.withLock {
                requireCurrentEngine(engine)
                installedVoice(engine, languageTag)
                AppResult.Success(Unit)
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        failureResult("Unable to check the offline Android voice", error)
    }

    suspend fun speak(text: String, languageTag: String): AppResult<Unit> = try {
        withContext(Dispatchers.Main.immediate) {
            if (text.isBlank()) {
                AppResult.Success(Unit)
            } else {
                requireLanguage(languageTag)
                if (text.length > TextToSpeech.getMaxSpeechInputLength()) {
                    throw TtsFailure("Text exceeds the Android TTS speech input limit")
                }
                // Registration and the surrounding finally share Main context, so prompt
                // cancellation while switching dispatchers cannot orphan a registered request.
                val request = transitions.withLock {
                    requireOpen()
                    currentCoroutineContext().ensureActive()
                    val stopped = stopLocked("Offline TTS request was replaced")
                    if (stopped is AppResult.Error) throw TtsFailure(stopped.message, stopped.cause)
                    requests.replace(UUID.randomUUID().toString())
                }
                try {
                    val engine = awaitEngine(request)
                    transitions.withLock {
                        currentCoroutineContext().ensureActive()
                        requireCurrentEngine(engine)
                        if (!requests.isCurrent(request)) {
                            throw CancellationException("Offline TTS request was replaced or stopped")
                        }
                        val voice = installedVoice(engine, languageTag)
                        if (engine.setVoice(voice) != TextToSpeech.SUCCESS) {
                            throw TtsFailure("The installed offline voice could not be selected")
                        }
                        acquireFocusLocked(request.id)
                        if (!request.beginPlayback()) {
                            throw CancellationException("Offline TTS request already ended")
                        }
                        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, request.id) !=
                            TextToSpeech.SUCCESS
                        ) {
                            requests.complete(
                                request.id,
                                AppResult.Error("Offline TTS could not queue speech")
                            )
                        }
                    }
                    withTimeoutOrNull(SPEAK_TIMEOUT_MS) { request.completion.await() }
                        ?: AppResult.Error("Offline TTS playback timed out")
                } finally {
                    // Cleanup cannot stop a newer request or abandon its audio focus.
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        transitions.withLock {
                            if (requests.isCurrent(request)) {
                                stopLocked("Offline TTS playback was cancelled or timed out")
                            }
                            releaseFocusLocked(request.id)
                        }
                    }
                }
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        failureResult("Offline Android TTS failed", error)
    }

    suspend fun stop(): AppResult<Unit> = try {
        withContext(Dispatchers.Main.immediate) {
            transitions.withLock { stopLocked("Offline TTS playback was stopped") }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        failureResult("Unable to stop offline Android TTS", error)
    }

    /** Permanently releases this owner; normal screen/session cleanup should call stop(). */
    suspend fun close(): AppResult<Unit> = try {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            transitions.withLock {
                if (closed) return@withLock AppResult.Success(Unit)
                closed = true
                val stopped = stopLocked("Offline TTS owner was closed")
                val slot = engineSlot
                val shutdownFailure = slot?.let {
                    disposeEngineLocked(it, TtsFailure("Offline TTS owner is closed"))
                }
                slot?.initializationJob?.cancel()
                ownerScope.cancel()
                if (stopped is AppResult.Error) stopped
                else if (shutdownFailure != null) {
                    failureResult("Unable to release offline Android TTS", shutdownFailure)
                } else AppResult.Success(Unit)
            }
        }
    } catch (error: Throwable) {
        failureResult("Unable to release offline Android TTS", error)
    }

    private suspend fun awaitEngine(request: TtsPlaybackRequest? = null): TextToSpeech {
        val slot = withContext(Dispatchers.Main.immediate) {
            transitions.withLock {
                requireOpen()
                engineSlot ?: createEngineLocked()
            }
        }
        return if (request == null) {
            slot.ready.await()
        } else {
            // Stop also wakes requests still waiting for engine initialization.
            select {
                slot.ready.onAwait { it }
                request.completion.onAwait {
                    throw CancellationException("Offline TTS request ended before playback")
                }
            }
        }
    }

    private fun createEngineLocked(): EngineSlot {
        val slot = EngineSlot()
        engineSlot = slot
        val engine = try {
            // The callback may run before construction returns; it captures only this deferred.
            TextToSpeech(context) { status -> slot.status.complete(status) }
        } catch (error: Throwable) {
            disposeEngineLocked(slot, TtsFailure("Offline Android TTS engine is unavailable", error))
            return slot
        }
        slot.engine = engine
        // The owner, rather than an individual readiness/speak caller, owns bounded initialization.
        // Cancelling one caller cannot orphan the engine or cancel another caller's initialization.
        slot.initializationJob = ownerScope.launch {
            try {
                val status = withTimeoutOrNull(INIT_TIMEOUT_MS) { slot.status.await() }
                    ?: throw TtsFailure("Offline Android TTS initialization timed out")
                transitions.withLock {
                    if (closed || engineSlot !== slot) throw TtsFailure("Offline TTS owner is closed")
                    if (status != TextToSpeech.SUCCESS) {
                        throw TtsFailure("Offline Android TTS initialization failed")
                    }
                    if (engine.setAudioAttributes(audioAttributes) != TextToSpeech.SUCCESS ||
                        engine.setOnUtteranceProgressListener(progressListener()) != TextToSpeech.SUCCESS
                    ) {
                        throw TtsFailure("Offline Android TTS playback setup failed")
                    }
                    slot.ready.complete(engine)
                }
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    transitions.withLock {
                        disposeEngineLocked(
                            slot,
                            if (error is TtsFailure) error
                            else TtsFailure("Offline Android TTS engine is unavailable", error)
                        )
                    }
                }
            }
        }
        return slot
    }

    private fun progressListener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            requests.complete(utteranceId, AppResult.Success(Unit))
        }

        override fun onError(utteranceId: String?) {
            requests.complete(utteranceId, AppResult.Error("Offline TTS synthesis failed"))
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            requests.complete(utteranceId, AppResult.Error("Offline TTS synthesis failed (code $errorCode)"))
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            requests.cancel(utteranceId, CancellationException("Offline TTS playback was interrupted"))
        }
    }

    private fun installedVoice(engine: TextToSpeech, languageTag: String): Voice {
        val candidates = engine.voices.orEmpty().map { voice ->
            OfflineTtsVoice(
                value = voice,
                name = voice.name,
                locale = voice.locale,
                requiresNetwork = voice.isNetworkConnectionRequired,
                installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty(),
                quality = voice.quality,
                latency = voice.latency
            )
        }
        return selectOfflineTtsVoice(candidates, languageTag)?.value
            ?: throw TtsFailure("Install an offline Android TTS voice for the selected language in system voice settings")
    }

    private fun acquireFocusLocked(requestId: String) {
        val manager = context.getSystemService(AudioManager::class.java)
            ?: throw TtsFailure("Android audio output is unavailable")
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                ) {
                    ownerScope.launch {
                        transitions.withLock {
                            if (focusLease?.requestId == requestId) {
                                stopLocked("Offline TTS lost audio focus")
                            }
                        }
                    }
                }
            }, Handler(Looper.getMainLooper()))
            .build()
        val result = try {
            manager.requestAudioFocus(request)
        } catch (error: Throwable) {
            runCatching { manager.abandonAudioFocusRequest(request) }
            throw TtsFailure("Android audio focus could not be requested", error)
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            runCatching { manager.abandonAudioFocusRequest(request) }
            throw TtsFailure("Android audio focus was denied; keep ChatBuddy in the foreground")
        }
        focusLease = FocusLease(requestId, manager, request)
    }

    private fun releaseFocusLocked(requestId: String? = null): AppResult<Unit> {
        val lease = focusLease ?: return AppResult.Success(Unit)
        if (requestId != null && requestId != lease.requestId) return AppResult.Success(Unit)
        focusLease = null
        return try {
            if (lease.manager.abandonAudioFocusRequest(lease.request) ==
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            ) AppResult.Success(Unit)
            else AppResult.Error("Android audio focus could not be released")
        } catch (error: Throwable) {
            failureResult("Android audio focus could not be released", error)
        }
    }

    private fun stopLocked(reason: String): AppResult<Unit> {
        val current = requests.current
        var stopped: AppResult<Unit> = AppResult.Success(Unit)
        if (current?.hasPlayback == true) {
            stopped = try {
                if (engineSlot?.engine?.stop() == TextToSpeech.SUCCESS) AppResult.Success(Unit)
                else AppResult.Error("Offline Android TTS could not stop playback")
            } catch (error: Throwable) {
                failureResult("Offline Android TTS could not stop playback", error)
            }
            val stopFailure = stopped as? AppResult.Error
            if (stopFailure != null) {
                // A failed stop must not leave an engine speaking after isolation ends.
                engineSlot?.let { slot ->
                    disposeEngineLocked(slot, TtsFailure(stopFailure.message, stopFailure.cause))
                    slot.initializationJob?.cancel()
                }
            }
        }
        current?.let { requests.cancel(it.id, CancellationException(reason)) }
        val released = releaseFocusLocked()
        return if (stopped is AppResult.Error) stopped else released
    }

    private fun disposeEngineLocked(slot: EngineSlot, error: Throwable): Throwable? {
        slot.ready.completeExceptionally(error)
        if (engineSlot === slot) engineSlot = null
        if (slot.disposed) return null
        slot.disposed = true
        return runCatching { slot.engine?.shutdown() }.exceptionOrNull()
    }

    private fun requireOpen() {
        if (closed) throw TtsFailure("Offline TTS owner is closed")
    }

    private fun requireCurrentEngine(engine: TextToSpeech) {
        requireOpen()
        if (engineSlot?.engine !== engine) throw TtsFailure("Offline Android TTS engine changed; retry playback")
    }

    private fun requireLanguage(languageTag: String) {
        if (offlineTtsLocale(languageTag) == null) throw TtsFailure("Select a valid language for offline TTS")
    }

    private fun failureResult(message: String, error: Throwable): AppResult.Error =
        AppResult.Error(if (error is TtsFailure) error.message ?: message else message, error)

    private companion object {
        const val INIT_TIMEOUT_MS = 10_000L
        const val SPEAK_TIMEOUT_MS = 60_000L
    }
}

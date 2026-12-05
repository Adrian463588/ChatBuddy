package com.chatbuddy.data.repository

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import androidx.core.content.ContextCompat
import com.chatbuddy.ai.voice.SileroVad
import com.chatbuddy.ai.voice.WhisperEngine
import com.chatbuddy.data.voice.AndroidOfflineTts
import com.chatbuddy.data.voice.AudioPlaybackGate
import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.VoiceCapabilities
import com.chatbuddy.domain.model.VoiceTranscript
import com.chatbuddy.domain.repository.VoiceRepository
import com.chatbuddy.domain.usecase.PcmFrameAccumulator
import com.chatbuddy.domain.usecase.SegmentSpeechUseCase
import com.chatbuddy.domain.usecase.mergeTranscriptOverlap
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AudioReadState {
    DATA,
    EMPTY,
    TERMINAL
}

internal fun classifyAudioRead(read: Int): AudioReadState = when {
    read > 0 -> AudioReadState.DATA
    read == 0 -> AudioReadState.EMPTY
    else -> AudioReadState.TERMINAL
}

internal fun normalizeLanguageTag(languageTag: String): String? =
    languageTag.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() && it != "auto" }

/**
 * Maps a BCP-47/Android language tag to the 2-letter ISO 639-1 code that
 * whisper.cpp expects (e.g. "in" → "id", "zh-CN" → "zh").
 * Whisper does NOT accept the legacy "in" code for Indonesian — it only
 * recognises "id". This function is the single place where all such
 * normalisations live so the C++ layer never sees ambiguous codes.
 */
internal fun normalizeWhisperLanguageTag(languageTag: String): String? {
    if (languageTag.trim().equals("auto", ignoreCase = true)) return "auto"
    val raw = normalizeLanguageTag(languageTag) ?: return null
    val lang = raw.substringBefore('-').substringBefore('_')
    return when (lang) {
        "in" -> "id"        // legacy Indonesian BCP-47 code → Whisper code
        else -> lang        // take base language only; Whisper doesn't use region codes
    }
}

@Singleton
class AndroidVoiceRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val whisper: WhisperEngine,
    private val sileroVad: SileroVad,
    private val speech: AndroidOfflineTts,
    private val playbackGate: AudioPlaybackGate
) : VoiceRepository {
    private val recordingActive = AtomicBoolean()
    private val finishRequested = AtomicBoolean()
    @Volatile private var activeRecorder: AudioRecord? = null

    override suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities> = withContext(Dispatchers.IO) {
        if (!hasMicrophonePermission()) return@withContext AppResult.Success(
            VoiceCapabilities(false, false, "Allow microphone access to start a conversation.", vadReady = false)
        )
        val vadReady = sileroVad.ensureLoaded()
        val loaded = whisper.ensureLoaded()
        val whisperReady = loaded is AppResult.Success
        val voice = speech.readiness(languageTag)
        AppResult.Success(
            VoiceCapabilities(
                whisperReady = whisperReady,
                offlineTtsReady = voice is AppResult.Success,
                message = when {
                    !vadReady -> "Voice activity detection is unavailable. Restart the app."
                    loaded is AppResult.Error -> loaded.message
                    voice is AppResult.Error -> voice.message
                    else -> "Offline speech is ready."
                },
                headsetConnected = isHeadsetConnected(),
                vadReady = vadReady
            )
        )
    }

    override suspend fun speak(text: String, languageTag: String): AppResult<Unit> = speech.speak(text, languageTag)
    override suspend fun stopSpeaking(): AppResult<Unit> = speech.stop()

    override suspend fun finishTranscription(): AppResult<Unit> = withContext(Dispatchers.IO) {
        finishRequested.set(true)
        runCatching { activeRecorder?.stop() }
        AppResult.Success(Unit)
    }

    override fun transcribe(languageTag: String): Flow<VoiceTranscript> = channelFlow {
        if (!recordingActive.compareAndSet(false, true)) {
            send(VoiceTranscript.Failed("The microphone is still stopping. Try again."))
            return@channelFlow
        }
        finishRequested.set(false)
        try {
            if (!hasMicrophonePermission()) {
                send(VoiceTranscript.Failed("Allow microphone access to start a conversation."))
                return@channelFlow
            }
            val language = normalizeWhisperLanguageTag(languageTag)
            if (language == null) {
                send(VoiceTranscript.Failed("Choose a supported spoken language."))
                return@channelFlow
            }
            when (val loaded = whisper.ensureLoaded()) {
                is AppResult.Error -> {
                    send(VoiceTranscript.Failed(loaded.message))
                    return@channelFlow
                }
                AppResult.Loading -> {
                    send(VoiceTranscript.Failed("Speech recognition is still preparing."))
                    return@channelFlow
                }
                is AppResult.Success -> Unit
            }
            if (!withContext(Dispatchers.IO) { sileroVad.ensureLoaded() }) {
                send(VoiceTranscript.Failed("Neural voice detection is unavailable. Restart the app."))
                return@channelFlow
            }
            if (finishRequested.get()) return@channelFlow
            val audioFrames = Channel<AudioFrame>(64) // Bounded backlog, never DROP_OLDEST.
            val decodingWindows = Channel<DecodeWindow>(4)
            val queued = AtomicInteger()
            val decoderBusy = AtomicBoolean()
            var finalizedUtterance = -1L
            val continuations = mutableMapOf<Long, VoiceTranscript.Final>()

            val decoder = launch(Dispatchers.Default) {
                try {
                    for (window in decodingWindows) {
                        queued.decrementAndGet()
                        if (window.preview && window.utterance <= finalizedUtterance) continue
                        // Playback may abandon a long in-progress utterance. Older
                        // continuation text must not accumulate across subsequent turns.
                        continuations.keys.removeAll { it < window.utterance }
                        decoderBusy.set(true)
                        if (!window.preview) send(VoiceTranscript.Decoding)
                        whisper.transcribe(window.samples, language, partial = window.preview).collect { event ->
                            when (event) {
                                is VoiceTranscript.Final -> {
                                    val prior = continuations[window.utterance]
                                    val text = mergeTranscriptOverlap(prior?.text.orEmpty(), event.text)
                                    if (text.length > MAX_TRANSCRIPT_CHARS) {
                                        throw IllegalStateException("This turn is too long. Pause between sentences.")
                                    }
                                    if (window.final) {
                                        continuations.remove(window.utterance)
                                        finalizedUtterance = window.utterance
                                        send(event.copy(text = text))
                                    } else {
                                        continuations[window.utterance] = event.copy(text = text)
                                        send(VoiceTranscript.Partial(text))
                                    }
                                }
                                is VoiceTranscript.Partial -> if (window.utterance > finalizedUtterance) {
                                    send(event.copy(text = mergeTranscriptOverlap(
                                        continuations[window.utterance]?.text.orEmpty(), event.text
                                    )))
                                }
                                VoiceTranscript.NoSpeech -> if (window.final) {
                                    val prior = continuations.remove(window.utterance)
                                    finalizedUtterance = window.utterance
                                    send(prior ?: VoiceTranscript.NoSpeech)
                                }
                                is VoiceTranscript.Failed -> throw IllegalStateException(event.message)
                                else -> Unit
                            }
                        }
                        decoderBusy.set(false)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    finishRequested.set(true)
                    runCatching { activeRecorder?.stop() }
                    // Wake pending producers too: an exited decoder must not leave a
                    // graceful-finalize send waiting forever behind a full queue.
                    decodingWindows.close(error)
                    audioFrames.close(error)
                } finally {
                    decoderBusy.set(false)
                }
            }
            val capture = launch(Dispatchers.IO) {
                var recorder: AudioRecord? = null
                var noiseSuppressor: NoiseSuppressor? = null
                try {
                    val audio = createRecorder()
                    recorder = audio.first
                    if (!audio.second && NoiseSuppressor.isAvailable()) {
                        noiseSuppressor = runCatching {
                            NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                        }.getOrNull()
                    }
                    activeRecorder = recorder
                    if (finishRequested.get()) return@launch
                    recorder.startRecording()
                    check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        "The microphone could not start. Check audio permissions and other recording apps."
                    }
                    send(VoiceTranscript.Listening)
                    val accumulator = PcmFrameAccumulator()
                    val buffer = ShortArray(SegmentSpeechUseCase.FRAME_SAMPLES)
                    while (isActive && !finishRequested.get()) {
                        val read = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                        when (classifyAudioRead(read)) {
                            AudioReadState.DATA -> {
                                val complete = mutableListOf<ShortArray>()
                                accumulator.append(buffer, read) { complete.add(it) }
                                complete.forEach {
                                    val frame = AudioFrame(it, playbackGate.generation, playbackGate.isSuppressed())
                                    check(audioFrames.trySend(frame).isSuccess) {
                                        "Audio processing cannot keep up. Pause, then restart the microphone."
                                    }
                                }
                            }
                            AudioReadState.EMPTY -> Unit
                            AudioReadState.TERMINAL -> if (!finishRequested.get()) {
                                error("Microphone input was interrupted. Stop other recording apps and try again.")
                            } else break
                        }
                    }
                    audioFrames.close()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    audioFrames.close(error)
                } finally {
                    runCatching { recorder?.stop() }
                    noiseSuppressor?.release()
                    recorder?.release()
                    activeRecorder = null
                    audioFrames.close()
                }
            }
            try {
                withContext(Dispatchers.Default) {
                    val segmenter = SegmentSpeechUseCase()
                    sileroVad.resetState()
                    var playbackGeneration = playbackGate.generation
                    var utterance = 0L
                    var previewSamples = 0
                    for (captured in audioFrames) {
                        currentCoroutineContext().ensureActive()
                        val generation = playbackGate.generation
                        if (generation != playbackGeneration || captured.generation != generation ||
                            captured.suppressed || playbackGate.isSuppressed()
                        ) {
                            playbackGeneration = generation
                            segmenter.reset()
                            sileroVad.resetState()
                            previewSamples = 0
                            continue
                        }
                        val frame = captured.samples
                        val probability = when (val result = sileroVad.infer(FloatArray(frame.size) { frame[it] / 32768f })) {
                            is AppResult.Success -> result.data
                            is AppResult.Error -> error(result.message)
                            AppResult.Loading -> error("Voice detection is still preparing.")
                        }
                        val wasSpeaking = segmenter.isSpeaking
                        val segment = segmenter.accept(frame, probability)
                        if (wasSpeaking && !segmenter.isSpeaking && segment == null) {
                            send(VoiceTranscript.NoSpeech)
                        }
                        if (!wasSpeaking && segmenter.isSpeaking) {
                            utterance++
                            previewSamples = 0
                            send(VoiceTranscript.SpeechStarted)
                        }
                        if (segment != null) {
                            queued.incrementAndGet()
                            if (decodingWindows.trySend(DecodeWindow(utterance, segment.samples, segment.final)).isFailure) {
                                queued.decrementAndGet()
                                error("Speech recognition cannot keep up. Pause, then restart the microphone.")
                            }
                            previewSamples = 0
                        } else if (segmenter.isSpeaking) {
                            previewSamples += frame.size
                            if (previewSamples >= PREVIEW_INTERVAL_SAMPLES && queued.get() == 0 && !decoderBusy.get()) {
                                segmenter.preview()?.let { samples ->
                                    queued.incrementAndGet()
                                    if (decodingWindows.trySend(DecodeWindow(utterance, samples, final = false, preview = true)).isFailure) {
                                        queued.decrementAndGet() // Only an optional preview may be skipped.
                                    }
                                }
                                previewSamples = 0
                            }
                        }
                    }
                    if (!playbackGate.isSuppressed()) {
                        segmenter.finish()?.let { segment ->
                            queued.incrementAndGet()
                            decodingWindows.send(DecodeWindow(utterance, segment.samples, final = true))
                        }
                    }
                    decodingWindows.close()
                    decoder.join()
                }
            } finally {
                withContext(NonCancellable) {
                    finishRequested.set(true)
                    runCatching { activeRecorder?.stop() }
                    capture.cancelAndJoin()
                    decodingWindows.cancel()
                    decoder.cancelAndJoin()
                    audioFrames.cancel()
                    sileroVad.resetState()
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            send(VoiceTranscript.Failed(error.message ?: "The microphone session failed. Try again."))
        } finally {
            recordingActive.set(false)
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun createRecorder(): Pair<AudioRecord, Boolean> {
        val minimum = AudioRecord.getMinBufferSize(
            SegmentSpeechUseCase.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimum > 0) { "This device does not support 16 kHz microphone input." }
        val manager = context.getSystemService(AudioManager::class.java)
        val unprocessed = manager?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
            .equals("true", ignoreCase = true)
        val sources = buildList {
            if (unprocessed) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        for (source in sources) {
            val recorder = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(AudioFormat.Builder()
                        .setSampleRate(SegmentSpeechUseCase.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(minimum, 4 * SegmentSpeechUseCase.FRAME_SAMPLES)).build()
            } catch (_: IllegalArgumentException) { continue }
            if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                return recorder to (source == MediaRecorder.AudioSource.UNPROCESSED)
            }
            recorder.release()
        }
        error("The microphone is unavailable. Close other recording apps and try again.")
    }

    private fun isHeadsetConnected(): Boolean {
        val manager = context.getSystemService(AudioManager::class.java) ?: return false
        return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            device.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE) ||
                (Build.VERSION.SDK_INT >= 31 &&
                    device.type in setOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }

    private data class DecodeWindow(val utterance: Long, val samples: ShortArray, val final: Boolean, val preview: Boolean = false)
    private data class AudioFrame(val samples: ShortArray, val generation: Long, val suppressed: Boolean)

    private companion object {
        const val PREVIEW_INTERVAL_SAMPLES = 4 * SegmentSpeechUseCase.SAMPLE_RATE
        const val MAX_TRANSCRIPT_CHARS = 12_000
    }
}

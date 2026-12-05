package com.chatbuddy.presentation.translate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.LanguageOption
import com.chatbuddy.domain.model.LiveConversationTurn
import com.chatbuddy.domain.model.LiveSpeaker
import com.chatbuddy.domain.model.LiveTranslationPhase
import com.chatbuddy.domain.model.TranslationRequest
import com.chatbuddy.domain.model.TranslationResult
import com.chatbuddy.domain.model.TranslationHistoryEntry
import com.chatbuddy.domain.model.VoiceCapabilities
import com.chatbuddy.domain.model.VoiceTranscript
import com.chatbuddy.domain.repository.TranslationRepository
import com.chatbuddy.domain.repository.TranslationHistoryRepository
import com.chatbuddy.domain.repository.VoiceRepository
import com.chatbuddy.domain.usecase.resolveConversationDirection
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TranslateMode {
    LIVE_CONVERSATION,
    TEXT_INPUT
}

enum class SayMiConversationMode {
    FREE_TALK,      // Continuous language detection; never blindly alternate speakers.
    TOUCH_TWO_WAY   // One microphone, two explicit language directions.
}

data class TranslationUiState(
    val translateMode: TranslateMode = TranslateMode.LIVE_CONVERSATION,
    val sayMiMode: SayMiConversationMode = SayMiConversationMode.TOUCH_TWO_WAY,
    val partnerFlipped: Boolean = false,
    val languages: List<LanguageOption> = emptyList(),
    val sourceLanguage: String = "en",
    val targetLanguage: String = "id",
    val sourceText: String = "",
    val result: TranslationResult? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val modelReady: Boolean = false,
    val modelChecking: Boolean = true,
    val modelDownloading: Boolean = false,
    val modelError: String? = null,
    val liveEnabled: Boolean = false,
    val livePhase: LiveTranslationPhase = LiveTranslationPhase.Idle,
    val liveTranscript: String = "",
    val liveTranslation: TranslationResult? = null,
    val liveError: String? = null,
    val liveChecking: Boolean = false,
    val liveSpeakTranslation: Boolean = true,
    val autoTurnTaking: Boolean = false,
    val voiceCapabilities: VoiceCapabilities? = null,
    val activeSpeaker: LiveSpeaker? = null,
    val conversationTurns: List<LiveConversationTurn> = emptyList(),
    val activePlayingAudioText: String? = null,
    val activePlaybackId: String? = null,
    val voiceSetupRequired: Boolean = false,
    val liveFinishing: Boolean = false,
    val history: List<TranslationHistoryEntry> = emptyList(),
    val historyError: String? = null
)

@HiltViewModel
class TranslationViewModel @Inject constructor(
    private val repository: TranslationRepository,
    private val voiceRepository: VoiceRepository,
    private val historyRepository: TranslationHistoryRepository
) : ViewModel() {
    private val _state = MutableStateFlow(TranslationUiState())
    val state: StateFlow<TranslationUiState> = _state.asStateFlow()

    private var translationJob: Job? = null
    private var modelJob: Job? = null
    private var liveJob: Job? = null
    private var finishJob: Job? = null
    private var playbackJob: Job? = null
    private var playbackStopJob: Job? = null
    private val playbackGeneration = AtomicLong(0L)
    private val translationGeneration = AtomicLong(0L)
    private val modelGeneration = AtomicLong(0L)
    private val liveGeneration = AtomicLong(0L)

    init {
        viewModelScope.launch {
            historyRepository.observeRecent()
                .catch { error ->
                    _state.update {
                        it.copy(
                            historyError = error.message
                                ?.trim()
                                ?.takeIf(String::isNotEmpty)
                                ?: "Unable to load translation history."
                        )
                    }
                }
                .collect { entries ->
                    _state.update { it.copy(history = entries, historyError = null) }
                }
        }
        viewModelScope.launch {
            val result = try {
                repository.availableLanguages()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                AppResult.Error("Unable to load translation languages.", error)
            }
            when (result) {
                is AppResult.Success -> {
                    val languages = result.data
                    val tags = languages.map(LanguageOption::tag).toSet()
                    val source = if ("en" in tags) "en" else languages.firstOrNull()?.tag.orEmpty()
                    val target = if ("id" in tags) "id" else languages
                        .firstOrNull { it.tag != source }
                        ?.tag
                        .orEmpty()
                    _state.update {
                        it.copy(
                            languages = languages,
                            sourceLanguage = source,
                            targetLanguage = target
                        )
                    }
                    refreshModelStatus()
                }
                is AppResult.Error -> _state.update {
                    it.copy(
                        error = result.message,
                        modelChecking = false,
                        modelError = result.message
                    )
                }
                AppResult.Loading -> _state.update { it.copy(modelChecking = true) }
            }
        }
    }

    fun setSourceLanguage(value: String) {
        stopLiveTranslationInternal(clearError = true)
        _state.update { it.copy(sourceLanguage = value, modelError = null) }
        refreshModelStatus()
        scheduleTranslation()
    }

    fun setTargetLanguage(value: String) {
        stopLiveTranslationInternal(clearError = true)
        _state.update { it.copy(targetLanguage = value, modelError = null) }
        refreshModelStatus()
        scheduleTranslation()
    }

    fun setSourceText(value: String) {
        if (_state.value.sourceText == value) return
        // The previous translation/utterance no longer belongs to the edited input.
        // Stop it before replacing the text so playback cannot lose its Stop action.
        if (_state.value.activePlaybackId != null) stopSpeaking()
        _state.update { it.copy(sourceText = value, result = null, error = null) }
        scheduleTranslation()
    }

    fun swapLanguages() {
        stopLiveTranslationInternal(clearError = true)
        _state.update {
            it.copy(
                sourceLanguage = it.targetLanguage,
                targetLanguage = it.sourceLanguage,
                modelError = null
            )
        }
        refreshModelStatus()
        scheduleTranslation()
    }

    fun setLiveSpeakTranslation(enabled: Boolean) {
        _state.update { it.copy(liveSpeakTranslation = enabled) }
        if (!enabled) stopSpeaking()
    }

    fun setAutoTurnTaking(enabled: Boolean) {
        setSayMiMode(if (enabled) SayMiConversationMode.FREE_TALK else SayMiConversationMode.TOUCH_TWO_WAY)
    }

    fun setSayMiMode(mode: SayMiConversationMode) {
        if (_state.value.sayMiMode == mode) return
        stopLiveTranslationInternal(clearError = true)
        _state.update { it.copy(sayMiMode = mode, autoTurnTaking = mode == SayMiConversationMode.FREE_TALK) }
    }

    fun setTranslateMode(mode: TranslateMode) {
        if (_state.value.translateMode != mode) stopLiveTranslation()
        _state.update { it.copy(translateMode = mode) }
    }

    fun togglePartnerFlipped() {
        _state.update { it.copy(partnerFlipped = !it.partnerFlipped) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            when (val result = safeOperation("Unable to clear translation history.") { historyRepository.clear() }) {
                is AppResult.Success -> _state.update { it.copy(historyError = null) }
                is AppResult.Error -> _state.update { it.copy(historyError = result.message) }
                AppResult.Loading -> Unit
            }
        }
    }

    fun toggleLiveTranslation() {
        if (_state.value.liveEnabled) finishLiveTurn()
        else if (_state.value.liveChecking) stopLiveTranslation()
        else startLiveTranslation()
    }

    fun toggleSpeaker(speaker: LiveSpeaker) {
        val current = _state.value
        if (current.liveEnabled && current.activeSpeaker == speaker) finishLiveTurn()
        else if (current.liveChecking && current.activeSpeaker == speaker) stopLiveTranslation()
        else startLiveTranslation(speaker)
    }

    /** Mic-button completion preserves the final spoken words. Navigation cancels immediately. */
    private fun finishLiveTurn() {
        if (_state.value.liveFinishing) return
        val session = liveGeneration.get()
        _state.update { it.copy(liveFinishing = true) }
        finishJob = viewModelScope.launch {
            val result = safeOperation("Unable to finish microphone capture.") { voiceRepository.finishTranscription() }
            if (result is AppResult.Error) {
                updateLive(session) { it.copy(liveError = result.message, liveFinishing = false) }
            }
        }
    }

    fun stopLiveTranslation() {
        stopLiveTranslationInternal(clearError = false)
    }

    fun replayTurnSpeech(turn: LiveConversationTurn, speakTranslation: Boolean = true) {
        playSpeech(
            text = if (speakTranslation) turn.translatedText else turn.sourceText,
            language = if (speakTranslation) turn.targetLanguage else turn.sourceLanguage,
            id = turn.id + if (speakTranslation) ":translation" else ":source"
        )
    }

    fun stopSpeaking() {
        val request = playbackGeneration.incrementAndGet()
        val previous = playbackJob
        previous?.cancel()
        playbackJob = null
        val previousStop = playbackStopJob
        playbackStopJob = viewModelScope.launch {
            previousStop?.join()
            val stopped = safeOperation("Unable to stop speech playback.") { voiceRepository.stopSpeaking() }
            if (stopped is AppResult.Error && playbackGeneration.get() == request) {
                _state.update { it.copy(liveError = stopped.message) }
            }
            previous?.join()
        }
        _state.update {
            it.copy(
                activePlayingAudioText = null, activePlaybackId = null,
                livePhase = if (it.liveEnabled && it.livePhase == LiveTranslationPhase.Speaking) {
                    LiveTranslationPhase.Listening
                } else it.livePhase
            )
        }
    }

    private fun playSpeech(text: String, language: String, id: String): Job? {
        if (text.isBlank()) return null
        if (_state.value.activePlaybackId == id) {
            stopSpeaking()
            return null
        }
        val request = playbackGeneration.incrementAndGet()
        val previous = playbackJob
        previous?.cancel()
        val stopping = playbackStopJob
        _state.update {
            it.copy(activePlayingAudioText = text, activePlaybackId = id, liveError = null,
                livePhase = if (it.liveEnabled) LiveTranslationPhase.Speaking else it.livePhase)
        }
        return viewModelScope.launch {
            try {
                stopping?.join()
                previous?.cancelAndJoin()
                currentCoroutineContext().ensureActive()
                val spoken = safeOperation("Offline speech playback failed. Check the installed voice.") {
                    voiceRepository.speak(text, language)
                }
                if (playbackGeneration.get() == request) {
                    _state.update {
                        it.copy(
                            liveError = if (spoken is AppResult.Error) spoken.message else it.liveError,
                            voiceSetupRequired = spoken is AppResult.Error
                        )
                    }
                }
            } finally {
                if (playbackGeneration.get() == request) {
                    _state.update {
                        it.copy(activePlayingAudioText = null, activePlaybackId = null,
                            livePhase = if (it.liveEnabled && it.livePhase == LiveTranslationPhase.Speaking) {
                                LiveTranslationPhase.Listening
                            } else it.livePhase)
                    }
                }
            }
        }.also { playbackJob = it }
    }

    fun clearConversationSession() {
        stopLiveTranslationInternal(clearError = true)
        _state.update { it.copy(conversationTurns = emptyList(), liveTranscript = "", liveTranslation = null) }
    }

    private fun stopLiveTranslationInternal(clearError: Boolean) {
        liveGeneration.incrementAndGet()
        liveJob?.cancel()
        finishJob?.cancel()
        // Keep the cancelled job until its recorder cleanup has finished; the next start joins it.
        stopSpeaking()
        _state.update {
            it.copy(liveEnabled = false, liveChecking = false, liveFinishing = false,
                livePhase = LiveTranslationPhase.Idle, activeSpeaker = null,
                liveError = if (clearError) null else it.liveError)
        }
    }

    fun startLiveTranslation(speaker: LiveSpeaker = LiveSpeaker.SPEAKER_A) {
        val initial = _state.value
        val validation = when {
            initial.sourceLanguage.isBlank() || initial.targetLanguage.isBlank() ||
                initial.sourceLanguage == initial.targetLanguage -> "Choose two different languages."
            initial.modelChecking || initial.modelDownloading -> "Wait for the offline language packs to finish preparing."
            !initial.modelReady -> "Download the selected offline language packs first."
            else -> null
        }
        if (validation != null) {
            _state.update { it.copy(liveEnabled = false, livePhase = LiveTranslationPhase.Error, liveError = validation) }
            return
        }
        val session = liveGeneration.incrementAndGet()
        val previous = liveJob
        previous?.cancel()
        val previousFinish = finishJob
        previousFinish?.cancel()
        stopSpeaking()
        val stopping = playbackStopJob
        val automatic = initial.sayMiMode == SayMiConversationMode.FREE_TALK
        val input = if (automatic) "auto" else if (speaker == LiveSpeaker.SPEAKER_B) initial.targetLanguage else initial.sourceLanguage
        val output = if (speaker == LiveSpeaker.SPEAKER_B) initial.sourceLanguage else initial.targetLanguage
        _state.update {
            it.copy(liveChecking = true, liveEnabled = false, liveFinishing = false,
                activeSpeaker = if (automatic) null else speaker, livePhase = LiveTranslationPhase.Starting,
                liveError = null, liveTranscript = "", liveTranslation = null, voiceSetupRequired = false)
        }
        liveJob = viewModelScope.launch {
            try {
                previous?.cancelAndJoin()
                previousFinish?.cancelAndJoin()
                stopping?.join()
                val readiness = safeOperation("The offline voice provider is unavailable.") {
                    voiceRepository.capabilities(output)
                }
                val capabilities = (readiness as? AppResult.Success)?.data
                    ?: error((readiness as? AppResult.Error)?.message ?: "Voice models are still preparing.")
                if (!capabilities.whisperReady || !capabilities.vadReady) error(capabilities.message)
                updateLive(session, allowIdle = true) {
                    it.copy(liveChecking = false, liveEnabled = true, voiceCapabilities = capabilities,
                        voiceSetupRequired = !capabilities.offlineTtsReady,
                        liveError = if (it.liveSpeakTranslation && !capabilities.offlineTtsReady) capabilities.message else null)
                }
                voiceRepository.transcribe(input).collect { transcript ->
                    currentCoroutineContext().ensureActive()
                    if (!isLiveSessionCurrent(session)) return@collect
                    when (transcript) {
                        VoiceTranscript.Listening -> updateLive(session) { it.copy(livePhase = LiveTranslationPhase.Listening) }
                        VoiceTranscript.SpeechStarted -> updateLive(session) {
                            it.copy(livePhase = LiveTranslationPhase.Transcribing, liveTranscript = "", liveTranslation = null)
                        }
                        VoiceTranscript.Decoding -> updateLive(session) { it.copy(livePhase = LiveTranslationPhase.Transcribing) }
                        VoiceTranscript.NoSpeech -> updateLive(session) {
                            it.copy(livePhase = LiveTranslationPhase.Listening, liveTranscript = "")
                        }
                        is VoiceTranscript.Partial -> updateLive(session) {
                            it.copy(livePhase = LiveTranslationPhase.Transcribing, liveTranscript = transcript.text)
                        }
                        is VoiceTranscript.Failed -> error(transcript.message)
                        is VoiceTranscript.Final -> {
                            val direction = if (automatic) {
                                resolveConversationDirection(transcript.languageTag, initial.sourceLanguage, initial.targetLanguage)
                            } else {
                                com.chatbuddy.domain.usecase.ConversationDirection(speaker, input, output)
                            }
                            if (direction == null) {
                                updateLive(session) {
                                    it.copy(livePhase = LiveTranslationPhase.Listening, liveTranscript = transcript.text,
                                        liveError = "The spoken language is uncertain or outside this pair. Use a language microphone.")
                                }
                            } else {
                                translateLiveTurn(session, direction.speaker, transcript, direction.source, direction.target)
                            }
                        }
                    }
                }
                if (isLiveSessionCurrent(session)) {
                    updateLive(session, allowIdle = true) {
                        it.copy(liveEnabled = false, liveChecking = false, liveFinishing = false,
                            livePhase = LiveTranslationPhase.Idle, activeSpeaker = null)
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                updateLive(session, allowIdle = true) {
                    it.copy(liveEnabled = false, liveChecking = false, liveFinishing = false,
                        livePhase = LiveTranslationPhase.Error, liveError = error.message ?: "The microphone session failed.")
                }
            } finally {
                // Await cancellation of this session's playback without touching a newer replay.
                if (isLiveSessionCurrent(session) && _state.value.livePhase == LiveTranslationPhase.Error) stopSpeaking()
            }
        }
    }

    private suspend fun translateLiveTurn(
        session: Long,
        speaker: LiveSpeaker,
        transcript: VoiceTranscript.Final,
        sourceLanguage: String,
        targetLanguage: String
    ) {
        val text = transcript.text.replace(Regex("<\\|[^>]*\\|>"), "").trim().take(12_000)
        if (text.isBlank()) return
        updateLive(session) {
            it.copy(activeSpeaker = speaker, livePhase = LiveTranslationPhase.Translating, liveTranscript = text,
                liveTranslation = null, liveError = null)
        }
        val request = TranslationRequest(text, sourceLanguage, targetLanguage)
        val translated = safeOperation("Live translation failed.") { repository.translate(request) }
        currentCoroutineContext().ensureActive()
        if (!isLiveSessionCurrent(session)) return
        if (translated !is AppResult.Success || translated.data.text.isBlank()) {
            updateLive(session) {
                it.copy(livePhase = LiveTranslationPhase.Listening,
                    liveError = (translated as? AppResult.Error)?.message ?: "The translation provider returned no text.")
            }
            return
        }
        val turn = LiveConversationTurn(speaker = speaker, sourceText = text,
            translatedText = translated.data.text, sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage, speakerLabel = transcript.speakerLabel)
        updateLive(session) {
            it.copy(liveTranslation = translated.data, conversationTurns = (it.conversationTurns + turn).takeLast(100),
                livePhase = LiveTranslationPhase.Listening)
        }
        recordHistory(request, translated.data)
        currentCoroutineContext().ensureActive()
        if (_state.value.liveSpeakTranslation && isLiveSessionCurrent(session)) {
            // Always attempt actual local playback: absent voices must produce an actionable result.
            playSpeech(turn.translatedText, targetLanguage, turn.id + ":translation")?.join()
        }
    }

    private suspend fun <T> safeOperation(message: String, operation: suspend () -> AppResult<T>): AppResult<T> =
        try {
            operation()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            AppResult.Error(message, error)
        } catch (error: LinkageError) {
            AppResult.Error(message, error)
        }

    fun downloadLanguageModels() {
        val current = _state.value
        if (current.sourceLanguage.isBlank() || current.targetLanguage.isBlank()) {
            _state.update { it.copy(modelError = "Select source and target languages first.") }
            return
        }
        val request = modelGeneration.incrementAndGet()
        modelJob?.cancel()
        modelJob = viewModelScope.launch {
            updateModel(request, current.sourceLanguage, current.targetLanguage) {
                it.copy(modelDownloading = true, modelChecking = false, modelError = null)
            }
            val downloadResult = try {
                repository.downloadModels(current.sourceLanguage, current.targetLanguage)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                AppResult.Error("Language pack download failed.", error)
            }
            currentCoroutineContext().ensureActive()
            when (downloadResult) {
                is AppResult.Error -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(
                        modelReady = false,
                        modelChecking = false,
                        modelDownloading = false,
                        modelError = downloadResult.message
                    )
                }
                AppResult.Loading -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(modelChecking = true, modelDownloading = true)
                }
                is AppResult.Success -> {
                    updateModel(request, current.sourceLanguage, current.targetLanguage) {
                        it.copy(modelChecking = true, modelDownloading = false, modelError = null)
                    }
                    val status = try {
                        repository.modelStatus(current.sourceLanguage, current.targetLanguage)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        AppResult.Error("Unable to verify the downloaded language pack.", error)
                    }
                    when (status) {
                        is AppResult.Success -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                            it.copy(
                                modelReady = status.data.ready,
                                modelChecking = false,
                                modelDownloading = false,
                                modelError = if (status.data.ready) null else {
                                    "Downloaded language pack is not ready yet. Try again."
                                }
                            )
                        }
                        is AppResult.Error -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                            it.copy(
                                modelReady = false,
                                modelChecking = false,
                                modelDownloading = false,
                                modelError = status.message
                            )
                        }
                        AppResult.Loading -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                            it.copy(modelReady = false, modelChecking = true, modelDownloading = false)
                        }
                    }
                }
            }
        }
    }

    private fun refreshModelStatus() {
        val request = modelGeneration.incrementAndGet()
        modelJob?.cancel()
        modelJob = viewModelScope.launch {
            val current = _state.value
            if (current.sourceLanguage.isBlank() || current.targetLanguage.isBlank()) {
                updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(modelReady = false, modelChecking = false, modelDownloading = false)
                }
                return@launch
            }
            updateModel(request, current.sourceLanguage, current.targetLanguage) {
                it.copy(modelChecking = true, modelError = null)
            }
            val result = try {
                repository.modelStatus(current.sourceLanguage, current.targetLanguage)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                AppResult.Error("Unable to check offline language packs.", error)
            }
            currentCoroutineContext().ensureActive()
            when (result) {
                is AppResult.Success -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(modelReady = result.data.ready, modelChecking = false, modelDownloading = false)
                }
                is AppResult.Error -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(
                        modelReady = false,
                        modelChecking = false,
                        modelDownloading = false,
                        modelError = result.message
                    )
                }
                AppResult.Loading -> updateModel(request, current.sourceLanguage, current.targetLanguage) {
                    it.copy(modelChecking = true)
                }
            }
        }
    }

    private fun scheduleTranslation() {
        val requestId = translationGeneration.incrementAndGet()
        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            delay(300)
            currentCoroutineContext().ensureActive()
            val current = _state.value
            if (requestId != translationGeneration.get()) return@launch
            if (current.sourceText.isBlank()) {
                _state.update { it.copy(result = null, loading = false, error = null) }
                return@launch
            }
            if (!current.modelReady || current.modelChecking || current.modelDownloading) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            _state.update { it.copy(loading = true, error = null) }
            val request = TranslationRequest(current.sourceText, current.sourceLanguage, current.targetLanguage)
            val result = try {
                repository.translate(request)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                AppResult.Error("Translation failed.", error)
            }
            currentCoroutineContext().ensureActive()
            if (requestId != translationGeneration.get()) return@launch
            when (result) {
                is AppResult.Success -> {
                    val isCurrent = _state.value.let {
                        it.sourceText == request.text &&
                            it.sourceLanguage == request.sourceLanguage &&
                            it.targetLanguage == request.targetLanguage
                    }
                    if (isCurrent) {
                        _state.update { it.copy(result = result.data, loading = false, error = null) }
                        recordHistory(request, result.data)
                    }
                }
                is AppResult.Error -> _state.update {
                    if (it.sourceText == request.text &&
                        it.sourceLanguage == request.sourceLanguage &&
                        it.targetLanguage == request.targetLanguage
                    ) {
                        it.copy(loading = false, error = result.message)
                    } else it
                }
                AppResult.Loading -> _state.update { it.copy(loading = true) }
            }
        }
    }

    private suspend fun recordHistory(request: TranslationRequest, result: TranslationResult) {
        if (request.text.isBlank() || result.text.isBlank()) return
        when (
            val saved = safeOperation("Unable to save translation history.") { historyRepository.add(
                TranslationHistoryEntry(
                    sourceText = request.text,
                    translatedText = result.text,
                    sourceLanguage = request.sourceLanguage,
                    targetLanguage = request.targetLanguage,
                    provider = result.provider,
                    createdAtEpochMs = System.currentTimeMillis()
                )
            ) }
        ) {
            is AppResult.Success -> _state.update { it.copy(historyError = null) }
            is AppResult.Error -> _state.update { it.copy(historyError = saved.message) }
            AppResult.Loading -> Unit
        }
    }

    private fun isLiveSessionCurrent(session: Long): Boolean = liveGeneration.get() == session

    private inline fun updateLive(
        session: Long,
        allowIdle: Boolean = false,
        crossinline transform: (TranslationUiState) -> TranslationUiState
    ) {
        _state.update { current ->
            if (isLiveSessionCurrent(session) && (allowIdle || current.liveEnabled)) {
                transform(current)
            } else {
                current
            }
        }
    }

    private inline fun updateModel(
        request: Long,
        sourceLanguage: String,
        targetLanguage: String,
        crossinline transform: (TranslationUiState) -> TranslationUiState
    ) {
        _state.update { current ->
            if (modelGeneration.get() == request &&
                current.sourceLanguage == sourceLanguage &&
                current.targetLanguage == targetLanguage
            ) {
                transform(current)
            } else {
                current
            }
        }
    }

    fun speak(text: String, languageTag: String = _state.value.targetLanguage) {
        playSpeech(text, languageTag, "text:$languageTag:$text")
    }
}

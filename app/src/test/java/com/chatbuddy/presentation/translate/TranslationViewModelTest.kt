package com.chatbuddy.presentation.translate

import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.LanguageOption
import com.chatbuddy.domain.model.LiveSpeaker
import com.chatbuddy.domain.model.LiveConversationTurn
import com.chatbuddy.domain.model.LiveTranslationPhase
import com.chatbuddy.domain.model.TranslationModelStatus
import com.chatbuddy.domain.model.TranslationProviderKind
import com.chatbuddy.domain.model.TranslationRequest
import com.chatbuddy.domain.model.TranslationResult
import com.chatbuddy.domain.model.TranslationHistoryEntry
import com.chatbuddy.domain.model.VoiceCapabilities
import com.chatbuddy.domain.model.VoiceTranscript
import com.chatbuddy.domain.repository.TranslationHistoryRepository
import com.chatbuddy.domain.repository.TranslationRepository
import com.chatbuddy.domain.repository.VoiceRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationViewModelTest {
    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun translationWaitsForTheOfflineModelAndUsesDebounce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RecordingTranslationRepository(modelReady = true)
        val viewModel = TranslationViewModel(repository, RecordingVoiceRepository(), EmptyHistoryRepository())
        advanceUntilIdle()

        viewModel.setSourceText("hello")
        advanceTimeBy(299)
        runCurrent()
        assertEquals(0, repository.translateCalls)

        advanceTimeBy(1)
        advanceUntilIdle()
        assertEquals(1, repository.translateCalls)
        assertEquals("translated: hello", viewModel.state.value.result?.text)
    }

    @Test
    fun downloadActionMakesTheManagedModelAvailable() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RecordingTranslationRepository(modelReady = false)
        val viewModel = TranslationViewModel(repository, RecordingVoiceRepository(), EmptyHistoryRepository())
        advanceUntilIdle()

        assertFalse(viewModel.state.value.modelReady)
        viewModel.downloadLanguageModels()
        advanceUntilIdle()

        assertEquals(1, repository.downloadCalls)
        assertTrue(viewModel.state.value.modelReady)
        assertFalse(viewModel.state.value.modelDownloading)
    }

    @Test
    fun liveConversationTranslatesFinalWhisperTurnAndReturnsToListening() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RecordingTranslationRepository(modelReady = true)
        val viewModel = TranslationViewModel(repository, RecordingVoiceRepository(maxTurns = 1), EmptyHistoryRepository())
        advanceUntilIdle()

        viewModel.toggleLiveTranslation()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.liveEnabled)
        assertEquals("translated: hello", viewModel.state.value.liveTranslation?.text)
        assertEquals("hello", viewModel.state.value.liveTranscript)
        assertEquals(LiveTranslationPhase.Listening, viewModel.state.value.livePhase)
        assertEquals(1, viewModel.state.value.conversationTurns.size)
        assertEquals(LiveSpeaker.SPEAKER_A, viewModel.state.value.conversationTurns.first().speaker)
    }

    @Test
    fun speakerATurnAndSpeakerBTurnRecordSeparateTurnsWithOppositeLanguagePairs() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RecordingTranslationRepository(modelReady = true)
        val viewModel = TranslationViewModel(repository, RecordingVoiceRepository(maxTurns = 2), EmptyHistoryRepository())
        advanceUntilIdle()
        viewModel.setAutoTurnTaking(false)

        viewModel.toggleSpeaker(LiveSpeaker.SPEAKER_A)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.conversationTurns.size)
        val turn1 = viewModel.state.value.conversationTurns.first()
        assertEquals(LiveSpeaker.SPEAKER_A, turn1.speaker)
        assertEquals("hello", turn1.sourceText)
        assertEquals("en", turn1.sourceLanguage)
        assertEquals("id", turn1.targetLanguage)

        viewModel.stopLiveTranslation()
        advanceUntilIdle()

        viewModel.toggleSpeaker(LiveSpeaker.SPEAKER_B)
        advanceUntilIdle()

        assertEquals(2, viewModel.state.value.conversationTurns.size)
        val turn2 = viewModel.state.value.conversationTurns[1]
        assertEquals(LiveSpeaker.SPEAKER_B, turn2.speaker)
        assertEquals("id", turn2.sourceLanguage)
        assertEquals("en", turn2.targetLanguage)

        viewModel.clearConversationSession()
        assertTrue(viewModel.state.value.conversationTurns.isEmpty())
    }

    @Test
    fun automaticModeUsesDetectedLanguageAndDoesNotForceAnotherSpeaker() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RecordingTranslationRepository(modelReady = true)
        val voiceRepo = RecordingVoiceRepository(maxTurns = 1)
        val viewModel = TranslationViewModel(repository, voiceRepo, EmptyHistoryRepository())
        advanceUntilIdle()

        assertFalse(viewModel.state.value.autoTurnTaking)
        viewModel.setAutoTurnTaking(true)
        assertTrue(viewModel.state.value.autoTurnTaking)

        viewModel.startLiveTranslation(LiveSpeaker.SPEAKER_A)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.conversationTurns.size)
        assertEquals(LiveSpeaker.SPEAKER_A, viewModel.state.value.conversationTurns.first().speaker)
        assertEquals(LiveSpeaker.SPEAKER_A, viewModel.state.value.activeSpeaker)
        assertEquals("auto", voiceRepo.lastInputLanguage)
        assertEquals(LiveTranslationPhase.Listening, viewModel.state.value.livePhase)
    }

    @Test
    fun cancelledLiveTurnCannotOverwriteTheNextSession() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val releaseFirstTurn = CompletableDeferred<Unit>()
        val repository = DelayedTranslationRepository(releaseFirstTurn)
        val viewModel = TranslationViewModel(repository, SequencedVoiceRepository(), EmptyHistoryRepository())
        advanceUntilIdle()

        viewModel.toggleLiveTranslation()
        runCurrent()
        assertEquals(1, repository.translateCalls)

        viewModel.stopLiveTranslation()
        viewModel.toggleLiveTranslation()
        releaseFirstTurn.complete(Unit) // Let the cancelled session finish cleanup before a new recorder.
        advanceUntilIdle()

        assertEquals("translated: new", viewModel.state.value.liveTranslation?.text)

        releaseFirstTurn.complete(Unit)
        advanceUntilIdle()

        assertEquals("translated: new", viewModel.state.value.liveTranslation?.text)
        assertEquals(LiveTranslationPhase.Listening, viewModel.state.value.livePhase)
    }

    @Test
    fun voiceFailureIsShownAndDoesNotLeaveLiveSessionActive() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = TranslationViewModel(
            RecordingTranslationRepository(modelReady = true),
            FailingVoiceRepository(),
            EmptyHistoryRepository()
        )
        advanceUntilIdle()

        viewModel.toggleLiveTranslation()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.liveEnabled)
        assertEquals(LiveTranslationPhase.Error, viewModel.state.value.livePhase)
        assertEquals("Microphone capture stopped unexpectedly", viewModel.state.value.liveError)
    }

    @Test
    fun replayTurnSpeechCanReplayTranslationOrSourceWithCorrectLanguage() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voiceRepo = RecordingVoiceRepository(maxTurns = 1)
        val viewModel = TranslationViewModel(
            RecordingTranslationRepository(modelReady = true),
            voiceRepo,
            EmptyHistoryRepository()
        )
        advanceUntilIdle()

        viewModel.toggleSpeaker(LiveSpeaker.SPEAKER_A)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.conversationTurns.size)
        val turn = viewModel.state.value.conversationTurns.first()

        // Replay translation (Indonesian)
        viewModel.replayTurnSpeech(turn, speakTranslation = true)
        advanceUntilIdle()
        assertEquals("translated: hello", voiceRepo.lastSpokenText)
        assertEquals("id", voiceRepo.lastSpokenLanguage)

        // Replay source text (English)
        viewModel.replayTurnSpeech(turn, speakTranslation = false)
        advanceUntilIdle()
        assertEquals("hello", voiceRepo.lastSpokenText)
        assertEquals("en", voiceRepo.lastSpokenLanguage)

        // Replay again while same text is active toggles stop
        viewModel.replayTurnSpeech(turn, speakTranslation = false)
        // Before completion, tapping again triggers stop
        viewModel.stopSpeaking()
        advanceUntilIdle()
        assertTrue(voiceRepo.stopSpeakingCalls > 0)
    }

    @Test
    fun noSpeechNeverReachesTheTranslationProvider() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val translation = RecordingTranslationRepository(true)
        val voice = ControlledVoiceRepository(listOf(VoiceTranscript.Listening, VoiceTranscript.NoSpeech))
        val model = TranslationViewModel(translation, voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.startLiveTranslation()
        advanceUntilIdle()
        assertEquals(0, translation.translateCalls)
        assertTrue(model.state.value.conversationTurns.isEmpty())
        model.stopLiveTranslation()
    }

    @Test
    fun automaticTwoWayDirectionUsesLanguageWithoutRestartingTheMicrophone() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voice = ControlledVoiceRepository(listOf(
            VoiceTranscript.Final("Halo", "id"),
            VoiceTranscript.Final("Sampai jumpa", "id"),
            VoiceTranscript.Final("I like music", "en")
        ))
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.setAutoTurnTaking(true)
        model.startLiveTranslation()
        advanceUntilIdle()
        assertEquals(listOf("id", "id", "en"), model.state.value.conversationTurns.map { it.sourceLanguage })
        assertEquals(1, voice.captureCalls)
        assertEquals("auto", voice.inputLanguage)
        model.stopLiveTranslation()
    }

    @Test
    fun uncertainLanguageIsNotFalselyAssignedOrTranslated() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val translation = RecordingTranslationRepository(true)
        val model = TranslationViewModel(translation,
            ControlledVoiceRepository(listOf(VoiceTranscript.Final("bonjour", "fr"))), EmptyHistoryRepository())
        advanceUntilIdle()
        model.setAutoTurnTaking(true)
        model.startLiveTranslation()
        advanceUntilIdle()
        assertEquals(0, translation.translateCalls)
        assertTrue(model.state.value.liveError!!.contains("uncertain"))
        model.stopLiveTranslation()
    }

    @Test
    fun replayExceptionBecomesActionableStateInsteadOfForceClose() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voice = ControlledVoiceRepository(emptyList(), speechFailure = true)
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.replayTurnSpeech(sampleTurn("one"))
        advanceUntilIdle()
        assertTrue(model.state.value.voiceSetupRequired)
        assertTrue(model.state.value.liveError!!.contains("playback failed"))
        assertEquals(null, model.state.value.activePlaybackId)
    }

    @Test
    fun stopAndReplacementReplayCannotClearTheNewPlaybackIdentity() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voice = ControlledVoiceRepository(emptyList(), waitForStop = true)
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.replayTurnSpeech(sampleTurn("one"))
        runCurrent()
        assertEquals("one:translation", model.state.value.activePlaybackId)
        model.stopSpeaking()
        model.replayTurnSpeech(sampleTurn("two"))
        runCurrent()
        assertEquals("two:translation", model.state.value.activePlaybackId)
        model.setLiveSpeakTranslation(false)
        runCurrent()
        assertEquals(null, model.state.value.activePlaybackId)
        assertTrue(voice.stopCalls > 0)
    }

    @Test
    fun replacementCaptureWaitsForAnOlderGracefulFinish() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val releaseFinish = CompletableDeferred<Unit>()
        val voice = ControlledVoiceRepository(listOf(VoiceTranscript.Listening), delayedFinish = releaseFinish)
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.startLiveTranslation(LiveSpeaker.SPEAKER_A)
        runCurrent()
        model.toggleSpeaker(LiveSpeaker.SPEAKER_A)
        runCurrent()
        assertTrue(voice.finishStarted)
        try {
            model.startLiveTranslation(LiveSpeaker.SPEAKER_B)
            runCurrent()
            assertEquals("A late platform finish must not touch a new recorder", 1, voice.captureCalls)
            releaseFinish.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, voice.captureCalls)
            assertEquals("id", voice.inputLanguage)
        } finally {
            releaseFinish.complete(Unit)
            model.stopLiveTranslation()
            advanceUntilIdle()
        }
    }

    @Test
    fun editingOrClearingTextStopsThePreviousPlaybackAndInvalidatesItsResult() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voice = ControlledVoiceRepository(emptyList(), waitForStop = true)
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.setTranslateMode(TranslateMode.TEXT_INPUT)
        model.setSourceText("First request")
        advanceUntilIdle()
        for (nextInput in listOf("Updated request", "")) {
            assertTrue(model.state.value.result != null)
            model.replayTurnSpeech(sampleTurn("text-replay"))
            runCurrent()
            assertEquals("text-replay:translation", model.state.value.activePlaybackId)
            val previousStopCount = voice.stopCalls
            model.setSourceText(nextInput)
            runCurrent()
            assertEquals(null, model.state.value.activePlaybackId)
            assertEquals(null, model.state.value.result)
            assertTrue(voice.stopCalls > previousStopCount)
            advanceUntilIdle()
        }
    }

    @Test
    fun stopPlaybackFailureIsShownInsteadOfSilentlyDiscarded() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val voice = ControlledVoiceRepository(emptyList(), stopFailure = true)
        val model = TranslationViewModel(RecordingTranslationRepository(true), voice, EmptyHistoryRepository())
        advanceUntilIdle()
        model.stopSpeaking()
        advanceUntilIdle()
        assertEquals("Audio output could not stop", model.state.value.liveError)
    }

    private fun sampleTurn(id: String) = LiveConversationTurn(
        id = id, speaker = LiveSpeaker.SPEAKER_B, sourceText = "halo", translatedText = "hello",
        sourceLanguage = "id", targetLanguage = "en"
    )

    private class ControlledVoiceRepository(
        private val events: List<VoiceTranscript>,
        private val speechFailure: Boolean = false,
        private val waitForStop: Boolean = false,
        private val delayedFinish: CompletableDeferred<Unit>? = null,
        private val stopFailure: Boolean = false
    ) : VoiceRepository {
        var captureCalls = 0
        var stopCalls = 0
        var inputLanguage: String? = null
        var finishStarted = false
        override suspend fun finishTranscription(): AppResult<Unit> {
            finishStarted = true
            delayedFinish?.let { withContext(NonCancellable) { it.await() } }
            return AppResult.Success(Unit)
        }
        override suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities> =
            AppResult.Success(VoiceCapabilities(true, true, "Installed offline test voice"))
        override fun transcribe(languageTag: String): Flow<VoiceTranscript> = flow {
            captureCalls++
            inputLanguage = languageTag
            events.forEach { emit(it) }
            awaitCancellation()
        }
        override suspend fun speak(text: String, languageTag: String): AppResult<Unit> {
            if (speechFailure) throw IllegalStateException("Engine failed")
            if (waitForStop) awaitCancellation()
            return AppResult.Success(Unit)
        }
        override suspend fun stopSpeaking(): AppResult<Unit> {
            stopCalls++
            if (stopFailure) return AppResult.Error("Audio output could not stop")
            return AppResult.Success(Unit)
        }
    }

    private class RecordingTranslationRepository(
        private var modelReady: Boolean
    ) : TranslationRepository {
        var translateCalls = 0
        var downloadCalls = 0

        override suspend fun availableLanguages(): AppResult<List<LanguageOption>> =
            AppResult.Success(
                listOf(
                    LanguageOption("en", "English"),
                    LanguageOption("id", "Indonesian")
                )
            )

        override suspend fun modelStatus(
            sourceLanguage: String,
            targetLanguage: String
        ): AppResult<TranslationModelStatus> = AppResult.Success(
            TranslationModelStatus(sourceLanguage, targetLanguage, modelReady)
        )

        override suspend fun downloadModels(sourceLanguage: String, targetLanguage: String): AppResult<Unit> {
            downloadCalls += 1
            modelReady = true
            return AppResult.Success(Unit)
        }

        override suspend fun translate(request: TranslationRequest): AppResult<TranslationResult> {
            translateCalls += 1
            return AppResult.Success(
                TranslationResult(
                    text = "translated: ${request.text}",
                    provider = TranslationProviderKind.ML_KIT_PLAY_SERVICES,
                    sourceLanguage = request.sourceLanguage,
                    targetLanguage = request.targetLanguage
                )
            )
        }
    }

    private class EmptyHistoryRepository : TranslationHistoryRepository {
        override fun observeRecent(limit: Int): Flow<List<TranslationHistoryEntry>> = emptyFlow()

        override suspend fun add(entry: TranslationHistoryEntry): AppResult<Unit> =
            AppResult.Success(Unit)

        override suspend fun clear(): AppResult<Unit> = AppResult.Success(Unit)
    }

    private class RecordingVoiceRepository(private val maxTurns: Int = 1) : VoiceRepository {
        var turns = 0
        var lastSpokenText: String? = null
        var lastSpokenLanguage: String? = null
        var stopSpeakingCalls = 0
        var lastInputLanguage: String? = null

        override suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities> =
            AppResult.Success(
                VoiceCapabilities(
                    whisperReady = true,
                    offlineTtsReady = true,
                    message = "Voice turn-taking is ready"
                )
            )

        override fun transcribe(languageTag: String): Flow<VoiceTranscript> = flow {
            lastInputLanguage = languageTag
            emit(VoiceTranscript.Listening)
            if (turns < maxTurns) {
                turns += 1
                emit(VoiceTranscript.Partial("hello"))
                emit(VoiceTranscript.Final("hello", if (languageTag == "auto") "en" else languageTag))
            }
            awaitCancellation()
        }

        override suspend fun speak(text: String, languageTag: String): AppResult<Unit> {
            lastSpokenText = text
            lastSpokenLanguage = languageTag
            return AppResult.Success(Unit)
        }

        override suspend fun stopSpeaking(): AppResult<Unit> {
            stopSpeakingCalls += 1
            return AppResult.Success(Unit)
        }
    }

    private class DelayedTranslationRepository(
        private val releaseFirstTurn: CompletableDeferred<Unit>
    ) : TranslationRepository {
        var translateCalls = 0

        override suspend fun availableLanguages(): AppResult<List<LanguageOption>> =
            AppResult.Success(
                listOf(
                    LanguageOption("en", "English"),
                    LanguageOption("id", "Indonesian")
                )
            )

        override suspend fun modelStatus(
            sourceLanguage: String,
            targetLanguage: String
        ): AppResult<TranslationModelStatus> =
            AppResult.Success(TranslationModelStatus(sourceLanguage, targetLanguage, ready = true))

        override suspend fun downloadModels(sourceLanguage: String, targetLanguage: String): AppResult<Unit> =
            AppResult.Success(Unit)

        override suspend fun translate(request: TranslationRequest): AppResult<TranslationResult> {
            translateCalls += 1
            if (request.text == "old") {
                withContext(NonCancellable) { releaseFirstTurn.await() }
            }
            return AppResult.Success(
                TranslationResult(
                    text = "translated: ${request.text}",
                    provider = TranslationProviderKind.ML_KIT_PLAY_SERVICES,
                    sourceLanguage = request.sourceLanguage,
                    targetLanguage = request.targetLanguage
                )
            )
        }
    }

    private class SequencedVoiceRepository : VoiceRepository {
        private var sessionCount = 0

        override suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities> =
            AppResult.Success(
                VoiceCapabilities(
                    whisperReady = true,
                    offlineTtsReady = false,
                    message = "Whisper is ready"
                )
            )

        override fun transcribe(languageTag: String): Flow<VoiceTranscript> = flow {
            sessionCount += 1
            emit(VoiceTranscript.Final(if (sessionCount == 1) "old" else "new"))
            awaitCancellation()
        }

        override suspend fun speak(text: String, languageTag: String): AppResult<Unit> =
            AppResult.Success(Unit)
    }

    private class FailingVoiceRepository : VoiceRepository {
        override suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities> =
            AppResult.Success(
                VoiceCapabilities(
                    whisperReady = true,
                    offlineTtsReady = false,
                    message = "Whisper is ready"
                )
            )

        override fun transcribe(languageTag: String): Flow<VoiceTranscript> = flow {
            emit(VoiceTranscript.Failed("Microphone capture stopped unexpectedly"))
        }

        override suspend fun speak(text: String, languageTag: String): AppResult<Unit> =
            AppResult.Success(Unit)
    }
}

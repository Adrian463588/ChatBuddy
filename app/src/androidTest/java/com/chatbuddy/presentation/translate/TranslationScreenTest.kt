package com.chatbuddy.presentation.translate

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.chatbuddy.domain.model.LanguageOption
import com.chatbuddy.domain.model.LiveConversationTurn
import com.chatbuddy.domain.model.LiveSpeaker
import com.chatbuddy.domain.model.LiveTranslationPhase
import com.chatbuddy.domain.model.TranslationHistoryEntry
import com.chatbuddy.domain.model.TranslationProviderKind
import com.chatbuddy.domain.model.TranslationResult
import com.chatbuddy.domain.model.VoiceCapabilities
import com.chatbuddy.ui.theme.ChatBuddyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TranslationScreenTest {
    @get:Rule val composeRule = createComposeRule()
    private lateinit var listState: LazyListState

    @Test
    fun searchableLanguagesSwapAndInputModeDispatchCallbacks() {
        val harness = Harness()
        mount(harness)
        scrollTo("translation-source-language")
        val sourceLanguageField = composeRule.onNodeWithContentDescription("First language language search")
        sourceLanguageField.performTextClearance()
        sourceLanguageField.performTextInput("indo")
        composeRule.onNode(hasText("Indonesian") and !hasSetTextAction()).performClick()
        scrollTo("translation-target-language")
        val targetLanguageField = composeRule.onNodeWithContentDescription("Second language language search")
        targetLanguageField.performTextClearance()
        targetLanguageField.performTextInput("engl")
        composeRule.onNode(hasText("English") and !hasSetTextAction()).performClick()
        click("translation-swap")
        click("translation-mode")
        composeRule.onNodeWithTag("translation-mode-TEXT_INPUT").performClick()
        scrollTo("translation-text-input")
        composeRule.onNodeWithTag("translation-text-input").performTextInput("typed text")
        assertTrue(harness.calls.containsAll(listOf("source:id", "target:en", "swap", "mode:TEXT_INPUT", "text:typed text")))
    }

    @Test
    fun manualAndAutomaticMicrophonesAndAutoSpeakDispatchCallbacks() {
        val harness = Harness()
        mount(harness)
        click("translation-microphone-a")
        click("translation-microphone-b")
        scrollTo("translation-auto-speak")
        composeRule.onNodeWithTag("translation-auto-speak").assertIsOn().performClick()
        click("translation-conversation-mode")
        composeRule.onNodeWithTag("translation-conversation-mode-FREE_TALK").performClick()
        click("translation-auto-microphone")
        composeRule.runOnIdle {
            harness.state = harness.state.copy(liveEnabled = true, livePhase = LiveTranslationPhase.Listening)
        }
        scrollTo("translation-auto-microphone")
        composeRule.onNodeWithTag("translation-auto-microphone").assertTextContains("Stop automatic conversation").performClick()
        assertEquals(listOf("microphone:SPEAKER_A", "microphone:SPEAKER_B", "auto-speak:false", "conversation:FREE_TALK", "automatic", "automatic"), harness.calls)
    }

    @Test
    fun setupActionsRemainAvailableAndMissingPacksDisableMicrophones() {
        val harness = Harness(readyState().copy(
            modelReady = false,
            modelError = "Language pack unavailable",
            voiceSetupRequired = true,
            voiceCapabilities = VoiceCapabilities(false, false, "Speech model missing")
        ))
        mount(harness)
        click("translation-download-pack")
        scrollTo("translation-microphone-a")
        composeRule.onNodeWithTag("translation-microphone-a").assertIsNotEnabled()
        scrollTo("translation-microphone-b")
        composeRule.onNodeWithTag("translation-microphone-b").assertIsNotEnabled()
        click("translation-model-setup")
        click("translation-voice-settings")
        composeRule.runOnIdle { harness.state = harness.state.copy(modelDownloading = true) }
        scrollTo("translation-download-pack")
        composeRule.onNodeWithTag("translation-download-pack").assertIsDisplayed().assertIsNotEnabled()
        assertEquals(listOf("download", "model-setup", "voice-settings"), harness.calls)
    }

    @Test
    fun cachedMissingSpeechModelDoesNotBlockRetryAfterPacksBecomeReady() {
        val harness = Harness(readyState().copy(
            modelReady = false,
            voiceCapabilities = VoiceCapabilities(false, false, "Speech model missing")
        ))
        mount(harness)
        scrollTo("translation-microphone-a")
        composeRule.onNodeWithTag("translation-microphone-a").assertIsNotEnabled()
        composeRule.runOnIdle { harness.state = harness.state.copy(modelReady = true) }
        for (tag in listOf("translation-microphone-a", "translation-microphone-b")) {
            scrollTo(tag)
            composeRule.onNodeWithTag(tag).assertIsEnabled().performClick()
        }
        click("translation-model-setup")
        click("translation-conversation-mode")
        composeRule.onNodeWithTag("translation-conversation-mode-FREE_TALK").performClick()
        scrollTo("translation-auto-microphone")
        composeRule.onNodeWithTag("translation-auto-microphone").assertIsEnabled().performClick()
        assertEquals(listOf("microphone:SPEAKER_A", "microphone:SPEAKER_B", "model-setup", "conversation:FREE_TALK", "automatic"), harness.calls)
    }

    @Test
    fun playbackUsesUniqueTurnKeysAndBothCopyActionsWork() {
        val turn = sampleTurn()
        val harness = Harness(readyState().copy(
            liveTranscript = turn.sourceText,
            liveTranslation = sampleResult(),
            conversationTurns = listOf(turn)
        ))
        mount(harness)
        click("translation-current-source-copy")
        click("translation-current-translation-copy")
        click("translation-current-source-playback")
        scrollTo("translation-current-source-playback")
        composeRule.onNodeWithTag("translation-current-source-playback").assertTextContains("Stop source speech in English")
        click("translation-current-source-playback")
        click("translation-current-translation-playback")
        assertEquals(listOf("copy:hello", "copy:halo", "replay:turn:source", "stop-playback", "replay:turn:translation"), harness.calls)
    }

    @Test
    fun savedHistoryIsFinalInBothModesAndSupportsReplayAndClear() {
        val harness = Harness(readyState().copy(history = listOf(historyEntry(7))))
        mount(harness)
        scrollTo("translation-history-entry-7")
        composeRule.runOnIdle {
            assertEquals("history:7", listState.layoutInfo.visibleItemsInfo.last().key)
            assertEquals(listState.layoutInfo.totalItemsCount - 1, listState.layoutInfo.visibleItemsInfo.last().index)
            harness.state = harness.state.copy(translateMode = TranslateMode.TEXT_INPUT)
        }
        scrollTo("translation-history-entry-7")
        composeRule.onNodeWithTag("translation-history-entry-7").assertIsDisplayed()
        click("translation-history-7-source-playback")
        click("translation-history-7-translation-playback")
        click("translation-history-7-translation-copy")
        click("translation-clear-history")
        assertEquals(listOf("replay:history:7:source", "replay:history:7:translation", "copy:halo", "clear-history"), harness.calls)
    }

    @Test
    fun transcriptAndPhaseChangesDoNotMoveReaderOutOfHistory() {
        val harness = Harness(readyState().copy(
            liveTranscript = "hello", liveEnabled = true,
            history = (1L..20L).map(::historyEntry)
        ))
        mount(harness)
        scrollTo("translation-history-18-translation")
        val position = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
        composeRule.runOnIdle {
            harness.state = harness.state.copy(liveTranscript = "hello again", livePhase = LiveTranslationPhase.Transcribing)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(position, listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }
    }

    @Test
    fun compactMediumExpandedAndLargeTextKeepTargetsWithinContentAndSingleScrollOwner() {
        val harness = Harness()
        var width by mutableStateOf(320)
        var fontScale by mutableStateOf(1f)
        mount(harness, width = { width }, fontScale = { fontScale })
        for ((nextWidth, nextScale) in listOf(320 to 1f, 600 to 1f, 840 to 1f, 320 to 2f)) {
            composeRule.runOnIdle { width = nextWidth; fontScale = nextScale }
            for (tag in listOf("translation-swap", "translation-microphone-a", "translation-microphone-b")) {
                scrollTo(tag)
                val control = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val content = composeRule.onNodeWithTag("translation-list").fetchSemanticsNode().boundsInRoot
                assertTrue(control.left >= content.left - 1f && control.right <= content.right + 1f)
                val density = content.width / minOf(nextWidth, 600)
                assertTrue("$tag must have a 48 dp target", control.height / density >= 47f)
                assertTrue("$tag must have a 48 dp target", control.width / density >= 47f)
            }
            val verticalScroll = hasScrollAction() and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            assertEquals(1, composeRule.onAllNodes(verticalScroll).fetchSemanticsNodes().size)
            click("translation-microphone-a")
            click("translation-microphone-b")
        }
        assertEquals(8, harness.calls.size)
    }

    @Test
    fun everyLivePhaseHasReadableStatusAndStartingCanBeStopped() {
        val harness = Harness()
        mount(harness)
        val labels = mapOf(
            LiveTranslationPhase.Idle to "Choose a microphone to start.",
            LiveTranslationPhase.Starting to "Preparing on-device speech recognition…",
            LiveTranslationPhase.Listening to "Listening in English",
            LiveTranslationPhase.Transcribing to "Transcribing speech on device…",
            LiveTranslationPhase.Translating to "Translating on device…",
            LiveTranslationPhase.Speaking to "Playing translated speech…",
            LiveTranslationPhase.Error to "Conversation stopped. Review the error below."
        )
        labels.forEach { (phase, label) ->
            composeRule.runOnIdle {
                harness.state = harness.state.copy(livePhase = phase, activeSpeaker = LiveSpeaker.SPEAKER_A)
            }
            scrollTo("translation-phase")
            composeRule.onNodeWithTag("translation-phase").assertTextContains(label)
        }
        composeRule.runOnIdle { harness.state = harness.state.copy(livePhase = LiveTranslationPhase.Starting, liveChecking = true) }
        click("translation-microphone-a")
        assertEquals(listOf("microphone:SPEAKER_A"), harness.calls)
    }

    @Test
    fun finishingUtteranceDisablesManualAndAutomaticControls() {
        val harness = Harness(readyState().copy(
            liveEnabled = true, liveFinishing = true,
            activeSpeaker = LiveSpeaker.SPEAKER_A,
            livePhase = LiveTranslationPhase.Transcribing
        ))
        mount(harness)
        scrollTo("translation-microphone-a")
        composeRule.onNodeWithTag("translation-microphone-a").assertIsNotEnabled()
        scrollTo("translation-microphone-b")
        composeRule.onNodeWithTag("translation-microphone-b").assertIsNotEnabled()
        composeRule.runOnIdle { harness.state = harness.state.copy(sayMiMode = SayMiConversationMode.FREE_TALK) }
        scrollTo("translation-auto-microphone")
        composeRule.onNodeWithTag("translation-auto-microphone").assertIsNotEnabled()
        assertTrue(harness.calls.isEmpty())
    }

    private fun mount(harness: Harness, width: () -> Int = { 320 }, fontScale: () -> Float = { 1f }) {
        composeRule.setContent {
            // Fit each requested logical width into the actual device pixels; no off-screen test surface.
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val pixels = with(LocalDensity.current) { maxWidth.toPx() }
                CompositionLocalProvider(LocalDensity provides Density(pixels / width(), fontScale())) {
                    ChatBuddyTheme {
                        listState = rememberLazyListState()
                        TranslationScreen(
                            state = harness.state,
                            onSourceLanguageChange = { harness.calls += "source:$it"; harness.state = harness.state.copy(sourceLanguage = it) },
                            onTargetLanguageChange = { harness.calls += "target:$it"; harness.state = harness.state.copy(targetLanguage = it) },
                            onSwapLanguages = { harness.calls += "swap" },
                            onTranslateModeChange = { harness.calls += "mode:$it"; harness.state = harness.state.copy(translateMode = it) },
                            onConversationModeChange = { harness.calls += "conversation:$it"; harness.state = harness.state.copy(sayMiMode = it) },
                            onSourceTextChange = { harness.calls += "text:$it"; harness.state = harness.state.copy(sourceText = it) },
                            onDownloadLanguageModels = { harness.calls += "download" },
                            onToggleSpeaker = { harness.calls += "microphone:$it" },
                            onToggleAutomatic = { harness.calls += "automatic" },
                            onAutoSpeakChange = { harness.calls += "auto-speak:$it"; harness.state = harness.state.copy(liveSpeakTranslation = it) },
                            onReplay = { turn, translation ->
                                val id = turn.id + (if (translation) ":translation" else ":source")
                                harness.calls += "replay:$id"
                                harness.state = harness.state.copy(activePlaybackId = id)
                            },
                            onStopPlayback = { harness.calls += "stop-playback"; harness.state = harness.state.copy(activePlaybackId = null) },
                            onCopy = { harness.calls += "copy:$it" },
                            onClearHistory = { harness.calls += "clear-history" },
                            onOpenModelSetup = { harness.calls += "model-setup" },
                            onOpenVoiceSettings = { harness.calls += "voice-settings" },
                            modifier = Modifier.fillMaxWidth(), listState = listState
                        )
                    }
                }
            }
        }
    }

    private fun scrollTo(tag: String) {
        composeRule.onNodeWithTag("translation-list").performScrollToNode(hasTestTag(tag))
    }

    private fun click(tag: String) {
        scrollTo(tag)
        composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
    }

    private class Harness(initial: TranslationUiState = readyState()) {
        var state by mutableStateOf(initial)
        val calls = mutableListOf<String>()
    }

    companion object {
        private fun readyState() = TranslationUiState(
            languages = listOf(LanguageOption("en", "English"), LanguageOption("id", "Indonesian")),
            modelReady = true, modelChecking = false,
            voiceCapabilities = VoiceCapabilities(true, true, "Ready")
        )

        private fun sampleResult() = TranslationResult("halo", TranslationProviderKind.ML_KIT_PLAY_SERVICES, "en", "id")

        private fun sampleTurn() = LiveConversationTurn(
            id = "turn", speaker = LiveSpeaker.SPEAKER_A, sourceText = "hello", translatedText = "halo",
            sourceLanguage = "en", targetLanguage = "id", timestamp = 0L
        )

        private fun historyEntry(id: Long) = TranslationHistoryEntry(
            id = id, sourceText = "hello", translatedText = "halo", sourceLanguage = "en", targetLanguage = "id",
            provider = TranslationProviderKind.ML_KIT_PLAY_SERVICES, createdAtEpochMs = id
        )
    }
}

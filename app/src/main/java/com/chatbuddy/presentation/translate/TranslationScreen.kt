package com.chatbuddy.presentation.translate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.chatbuddy.R
import com.chatbuddy.domain.model.LiveConversationTurn
import com.chatbuddy.domain.model.LiveSpeaker
import com.chatbuddy.domain.model.LiveTranslationPhase

/** State and effects are owned by the caller; this screen never starts audio or downloads. */
@Composable
internal fun TranslationScreen(
    state: TranslationUiState,
    onSourceLanguageChange: (String) -> Unit,
    onTargetLanguageChange: (String) -> Unit,
    onSwapLanguages: () -> Unit,
    onTranslateModeChange: (TranslateMode) -> Unit,
    onConversationModeChange: (SayMiConversationMode) -> Unit,
    onSourceTextChange: (String) -> Unit,
    onDownloadLanguageModels: () -> Unit,
    onToggleSpeaker: (LiveSpeaker) -> Unit,
    onToggleAutomatic: () -> Unit,
    onAutoSpeakChange: (Boolean) -> Unit,
    onReplay: (LiveConversationTurn, Boolean) -> Unit,
    onStopPlayback: () -> Unit,
    onCopy: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenModelSetup: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    modifier: Modifier = Modifier,
    platformError: String? = null,
    listState: LazyListState = rememberLazyListState()
) {
    val sourceName = languageName(state, state.sourceLanguage)
    val targetName = languageName(state, state.targetLanguage)
    val live = state.translateMode == TranslateMode.LIVE_CONVERSATION
    val sourceText = if (live) state.liveTranscript else state.sourceText
    val result = if (live) state.liveTranslation else state.result
    val textTurn = remember(state.sourceText, state.result) {
        state.result?.let {
            LiveConversationTurn(
                speaker = LiveSpeaker.SPEAKER_A,
                sourceText = state.sourceText,
                translatedText = it.text,
                sourceLanguage = it.sourceLanguage,
                targetLanguage = it.targetLanguage
            )
        }
    }
    val currentTurn = if (live) {
        result?.let { translated ->
            state.conversationTurns.lastOrNull {
                it.translatedText == translated.text && it.sourceLanguage == translated.sourceLanguage &&
                    it.targetLanguage == translated.targetLanguage
            }
        }
    } else textTurn
    val errors = listOfNotNull(platformError, state.liveError, state.error).distinct()

    BoxWithConstraints(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val compact = minOf(maxWidth, 600.dp) < 480.dp || LocalDensity.current.fontScale >= 1.3f
        // Stable keys preserve the reader's position; transcript updates never force a scroll.
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxSize().testTag("translation-list"),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "input-mode") {
                ChoiceMenu(
                    label = stringResource(R.string.translation_input_mode),
                    value = state.translateMode,
                    choices = listOf(
                        TranslateMode.LIVE_CONVERSATION to stringResource(R.string.translation_live_mode),
                        TranslateMode.TEXT_INPUT to stringResource(R.string.translation_text_mode)
                    ),
                    onSelected = onTranslateModeChange,
                    tag = "translation-mode"
                )
            }
            item(key = "languages") {
                TranslationCard {
                    AdaptivePair(compact = compact, first = {
                        LanguageDropdown(
                            label = stringResource(R.string.translation_from),
                            selected = state.sourceLanguage,
                            languages = state.languages,
                            onSelected = onSourceLanguageChange,
                            modifier = Modifier.fillMaxWidth().testTag("translation-source-language")
                        )
                    }, second = {
                        LanguageDropdown(
                            label = stringResource(R.string.translation_to),
                            selected = state.targetLanguage,
                            languages = state.languages,
                            onSelected = onTargetLanguageChange,
                            modifier = Modifier.fillMaxWidth().testTag("translation-target-language")
                        )
                    })
                    OutlinedButton(
                        onClick = onSwapLanguages,
                        enabled = state.languages.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("translation-swap")
                    ) { Text(stringResource(R.string.translation_swap)) }
                }
            }
            if (!state.modelReady || state.modelChecking || state.modelDownloading || state.modelError != null) {
                item(key = "pack-setup") {
                    TranslationCard {
                        Text(
                            stringResource(when {
                                state.modelDownloading -> R.string.translation_pack_downloading
                                state.modelChecking -> R.string.translation_pack_checking
                                else -> R.string.translation_pack_needed
                            }),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                        state.modelError?.let { ErrorText(it) }
                        Button(
                            onClick = onDownloadLanguageModels,
                            enabled = !state.modelChecking && !state.modelDownloading && state.languages.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("translation-download-pack")
                        ) {
                            Text(stringResource(if (state.modelError == null) {
                                R.string.translation_download_pack
                            } else R.string.translation_retry_pack))
                        }
                    }
                }
            }
            if (live) {
                item(key = "live-controls") {
                    TranslationCard {
                        ChoiceMenu(
                            label = stringResource(R.string.translation_conversation_mode),
                            value = state.sayMiMode,
                            choices = listOf(
                                SayMiConversationMode.TOUCH_TWO_WAY to stringResource(R.string.translation_manual_mode),
                                SayMiConversationMode.FREE_TALK to stringResource(R.string.translation_automatic_mode)
                            ),
                            onSelected = onConversationModeChange,
                            tag = "translation-conversation-mode"
                        )
                        val phaseLabel = phaseLabel(state, sourceName, targetName)
                        Text(
                            phaseLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("translation-phase").semantics { liveRegion = LiveRegionMode.Polite }
                        )
                        val active = state.liveEnabled || state.liveChecking || state.livePhase == LiveTranslationPhase.Starting
                        // Each start rechecks speech capability; cached failures must not block retry.
                        val canStart = state.modelReady && !state.modelChecking && !state.modelDownloading
                        if (state.sayMiMode == SayMiConversationMode.FREE_TALK) {
                            Text(stringResource(R.string.translation_automatic_hint), style = MaterialTheme.typography.bodyMedium)
                            Button(
                                onClick = onToggleAutomatic,
                                enabled = !state.liveFinishing && (active || canStart),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("translation-auto-microphone").semantics { stateDescription = phaseLabel }
                            ) {
                                Icon(if (active) Icons.Outlined.Stop else Icons.Outlined.Mic, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(if (active) R.string.translation_stop_automatic else R.string.translation_start_automatic))
                            }
                        } else {
                            AdaptivePair(compact, first = {
                                MicrophoneButton(
                                    sourceName, active && state.activeSpeaker == LiveSpeaker.SPEAKER_A,
                                    canStart, phaseLabel, "translation-microphone-a", state.liveFinishing
                                ) { onToggleSpeaker(LiveSpeaker.SPEAKER_A) }
                            }, second = {
                                MicrophoneButton(
                                    targetName, active && state.activeSpeaker == LiveSpeaker.SPEAKER_B,
                                    canStart, phaseLabel, "translation-microphone-b", state.liveFinishing
                                ) { onToggleSpeaker(LiveSpeaker.SPEAKER_B) }
                            })
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .testTag("translation-auto-speak").toggleable(
                                    value = state.liveSpeakTranslation,
                                    role = Role.Switch,
                                    onValueChange = onAutoSpeakChange
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(stringResource(R.string.translation_auto_speak), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = state.liveSpeakTranslation, onCheckedChange = null)
                        }
                    }
                }
            } else {
                item(key = "text-input") {
                    OutlinedTextField(
                        value = state.sourceText,
                        onValueChange = onSourceTextChange,
                        label = { Text(stringResource(R.string.translation_source_text)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("translation-text-input")
                    )
                    if (state.loading) {
                        Text(
                            stringResource(R.string.translation_translating),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                }
            }
            if (errors.isNotEmpty() || state.voiceSetupRequired || state.voiceCapabilities?.whisperReady == false) {
                item(key = "voice-errors") {
                    TranslationCard {
                        errors.forEach { ErrorText(it) }
                        if (state.voiceCapabilities?.whisperReady == false) {
                            OutlinedButton(
                                onClick = onOpenModelSetup,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("translation-model-setup")
                            ) { Text(stringResource(R.string.translation_model_setup)) }
                        }
                        if (state.voiceSetupRequired) {
                            Text(stringResource(R.string.translation_voice_needed), style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(
                                onClick = onOpenVoiceSettings,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("translation-voice-settings")
                            ) { Text(stringResource(R.string.translation_voice_settings)) }
                        }
                    }
                }
            }
            if ((live && sourceText.isNotBlank()) || result != null) {
                item(key = "current") {
                    TranslationCard {
                        Text(
                            stringResource(R.string.translation_current),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        if (live && sourceText.isNotBlank()) {
                            TranslationTextBlock(
                                label = stringResource(R.string.translation_transcript), text = sourceText,
                                turn = currentTurn?.takeIf { it.sourceText == sourceText }, translation = false,
                                tag = "translation-current-source", state = state, compact = compact,
                                onReplay = onReplay, onStopPlayback = onStopPlayback, onCopy = onCopy
                            )
                        }
                        result?.let {
                            TranslationTextBlock(
                                label = stringResource(R.string.translation_result), text = it.text,
                                turn = currentTurn, translation = true,
                                tag = "translation-current-translation", state = state, compact = compact,
                                onReplay = onReplay, onStopPlayback = onStopPlayback, onCopy = onCopy
                            )
                        }
                    }
                }
            }
            // Persisted history is the final content in BOTH input modes, never a nested list.
            item(key = "history-header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.translation_history),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("translation-history").semantics { heading() }
                    )
                    if (state.history.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onClearHistory,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("translation-clear-history")
                        ) { Text(stringResource(R.string.translation_clear_history)) }
                    }
                    state.historyError?.let { ErrorText(it) }
                    if (state.history.isEmpty()) Text(stringResource(R.string.translation_history_empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(state.history, key = { "history:${it.id}" }) { entry ->
                val turn = LiveConversationTurn(
                    id = "history:${entry.id}",
                    speaker = if (entry.sourceLanguage == state.targetLanguage) LiveSpeaker.SPEAKER_B else LiveSpeaker.SPEAKER_A,
                    sourceText = entry.sourceText, translatedText = entry.translatedText,
                    sourceLanguage = entry.sourceLanguage, targetLanguage = entry.targetLanguage,
                    timestamp = entry.createdAtEpochMs
                )
                TranslationCard(modifier = Modifier.testTag("translation-history-entry-${entry.id}")) {
                    Text(
                        stringResource(R.string.translation_language_direction, languageName(state, entry.sourceLanguage), languageName(state, entry.targetLanguage)),
                        style = MaterialTheme.typography.labelLarge
                    )
                    TranslationTextBlock(
                        label = stringResource(R.string.translation_source_text), text = entry.sourceText,
                        turn = turn, translation = false, tag = "translation-history-${entry.id}-source",
                        state = state, compact = compact, onReplay = onReplay, onStopPlayback = onStopPlayback, onCopy = onCopy
                    )
                    TranslationTextBlock(
                        label = stringResource(R.string.translation_result), text = entry.translatedText,
                        turn = turn, translation = true, tag = "translation-history-${entry.id}-translation",
                        state = state, compact = compact, onReplay = onReplay, onStopPlayback = onStopPlayback, onCopy = onCopy
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun AdaptivePair(compact: Boolean, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    if (compact) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { first(); second() }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) { first() }
            Column(Modifier.weight(1f)) { second() }
        }
    }
}

@Composable
private fun <T> ChoiceMenu(label: String, value: T, choices: List<Pair<T, String>>, onSelected: (T) -> Unit, tag: String) {
    var expanded by remember { mutableStateOf(false) }
    val valueLabel = choices.first { it.first == value }.second
    Column {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
                .semantics { stateDescription = valueLabel }
        ) {
            Text(stringResource(R.string.translation_choice_label, label, valueLabel), Modifier.weight(1f))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (choice, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { expanded = false; onSelected(choice) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-$choice").semantics { selected = choice == value }
                )
            }
        }
    }
}

@Composable
private fun MicrophoneButton(language: String, active: Boolean, canStart: Boolean, phase: String, tag: String, finishing: Boolean, onClick: () -> Unit) {
    val stopped = stringResource(R.string.translation_stopped)
    Button(
        onClick = onClick, enabled = !finishing && (active || canStart),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
            .semantics { stateDescription = if (active) phase else stopped }
    ) {
        Icon(if (active) Icons.Outlined.Stop else Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (active) R.string.translation_stop_language else R.string.translation_speak_language, language))
    }
}

@Composable
private fun TranslationTextBlock(
    label: String, text: String, turn: LiveConversationTurn?, translation: Boolean, tag: String,
    state: TranslationUiState, compact: Boolean, onReplay: (LiveConversationTurn, Boolean) -> Unit,
    onStopPlayback: () -> Unit, onCopy: (String) -> Unit
) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(tag)) }
    AdaptivePair(compact, first = {
        OutlinedButton(
            onClick = { onCopy(text) }, enabled = text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag-copy")
        ) { Text(stringResource(if (translation) R.string.translation_copy_result else R.string.translation_copy_source)) }
    }, second = {
        if (turn != null) {
            val playing = state.activePlaybackId == turn.id + (if (translation) ":translation" else ":source")
            val language = languageName(state, if (translation) turn.targetLanguage else turn.sourceLanguage)
            val action = when {
                translation && playing -> R.string.translation_stop_result
                translation -> R.string.translation_play_result
                playing -> R.string.translation_stop_source
                else -> R.string.translation_play_source
            }
            OutlinedButton(
                onClick = { if (playing) onStopPlayback() else onReplay(turn, translation) },
                // A retry must stay available after the user installs an offline voice in Settings.
                enabled = playing || text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag-playback")
            ) {
                Icon(if (playing) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(action, language))
            }
        }
    })
}

@Composable
private fun ErrorText(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

private fun languageName(state: TranslationUiState, tag: String): String =
    state.languages.firstOrNull { it.tag == tag }?.displayName ?: tag

@Composable
private fun phaseLabel(state: TranslationUiState, sourceName: String, targetName: String): String = when (state.livePhase) {
    LiveTranslationPhase.Idle -> stringResource(R.string.translation_idle)
    LiveTranslationPhase.Starting -> stringResource(R.string.translation_starting)
    LiveTranslationPhase.Listening -> if (state.sayMiMode == SayMiConversationMode.FREE_TALK || state.activeSpeaker == null) {
        stringResource(R.string.translation_listening)
    } else stringResource(R.string.translation_listening_language, if (state.activeSpeaker == LiveSpeaker.SPEAKER_B) targetName else sourceName)
    LiveTranslationPhase.Transcribing -> stringResource(R.string.translation_transcribing)
    LiveTranslationPhase.Translating -> stringResource(R.string.translation_translating)
    LiveTranslationPhase.Speaking -> stringResource(R.string.translation_speaking)
    LiveTranslationPhase.Error -> stringResource(R.string.translation_error_state)
}

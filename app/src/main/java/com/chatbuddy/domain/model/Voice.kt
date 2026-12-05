package com.chatbuddy.domain.model

sealed interface VoiceTranscript {
    data object Listening : VoiceTranscript
    data object SpeechStarted : VoiceTranscript
    data object Decoding : VoiceTranscript
    data object NoSpeech : VoiceTranscript
    data class Partial(val text: String) : VoiceTranscript
    data class Final(
        val text: String,
        val languageTag: String? = null,
        val speakerLabel: String? = null
    ) : VoiceTranscript
    data class Failed(val message: String) : VoiceTranscript
}

data class VoiceCapabilities(
    val whisperReady: Boolean,
    val offlineTtsReady: Boolean,
    val message: String,
    val headsetConnected: Boolean = false,
    val vadReady: Boolean = true,
    val speakerIdentificationReady: Boolean = false
)

enum class LiveTranslationPhase {
    Idle,
    Starting,
    Listening,
    Transcribing,
    Translating,
    Speaking,
    Error
}

enum class LiveSpeaker {
    SPEAKER_A,
    SPEAKER_B
}

data class LiveConversationTurn(
    val id: String = java.util.UUID.randomUUID().toString(),
    val speaker: LiveSpeaker,
    val sourceText: String,
    val translatedText: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val timestamp: Long = System.currentTimeMillis(),
    val speakerLabel: String? = null
)

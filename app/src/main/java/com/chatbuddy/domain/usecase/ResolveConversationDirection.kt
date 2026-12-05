package com.chatbuddy.domain.usecase

import com.chatbuddy.domain.model.LiveSpeaker
import java.util.Locale

data class ConversationDirection(val speaker: LiveSpeaker, val source: String, val target: String)

/** Language direction is not acoustic speaker identity. Unknown languages remain unassigned. */
fun resolveConversationDirection(detected: String?, source: String, target: String): ConversationDirection? {
    val language = canonicalVoiceLanguage(detected.orEmpty())
    return when {
        language.isBlank() || canonicalVoiceLanguage(source) == canonicalVoiceLanguage(target) -> null
        language == canonicalVoiceLanguage(source) -> ConversationDirection(LiveSpeaker.SPEAKER_A, source, target)
        language == canonicalVoiceLanguage(target) -> ConversationDirection(LiveSpeaker.SPEAKER_B, target, source)
        else -> null
    }
}

private fun canonicalVoiceLanguage(tag: String): String = tag.trim().lowercase(Locale.ROOT)
    .substringBefore('-').substringBefore('_').let { if (it == "in") "id" else it }

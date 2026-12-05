package com.chatbuddy.domain.repository

import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.VoiceCapabilities
import com.chatbuddy.domain.model.VoiceTranscript
import kotlinx.coroutines.flow.Flow

interface VoiceRepository {
    suspend fun capabilities(languageTag: String): AppResult<VoiceCapabilities>
    fun transcribe(languageTag: String): Flow<VoiceTranscript>
    /** Ends capture after preserving its pending speech; lifecycle cancellation discards it. */
    suspend fun finishTranscription(): AppResult<Unit> = AppResult.Success(Unit)
    suspend fun speak(text: String, languageTag: String): AppResult<Unit>
    suspend fun stopSpeaking(): AppResult<Unit> = AppResult.Success(Unit)
}

package com.chatbuddy.ai.voice

import androidx.annotation.Keep

@Keep
internal data class WhisperDecodeResult(val status: Int, val text: String, val languageTag: String) {
    companion object {
        const val SPEECH = 0
        const val NO_SPEECH = 1
        const val ERROR = 2
        const val CANCELLED = 3
    }
}

internal object WhisperNative {
    init {
        System.loadLibrary("chatbuddy_whisper")
    }

    external fun nativeInit(): Boolean
    external fun nativeLoad(modelPath: String): Int
    external fun nativeIsLoaded(): Boolean
    external fun nativeTranscribe(
        samples: ShortArray,
        languageTag: String,
        partial: Boolean,
        requestId: Long
    ): WhisperDecodeResult
    external fun nativeCancel(requestId: Long)
    external fun nativeClose()
}

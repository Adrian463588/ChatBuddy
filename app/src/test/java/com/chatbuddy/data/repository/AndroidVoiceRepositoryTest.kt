package com.chatbuddy.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidVoiceRepositoryTest {
    @Test fun negativeAudioReadIsTerminal() {
        assertEquals(AudioReadState.TERMINAL, classifyAudioRead(-6))
    }

    @Test fun zeroAudioReadIsEmptyButNotTerminal() {
        assertEquals(AudioReadState.EMPTY, classifyAudioRead(0))
    }

    @Test fun partialAudioReadIsData() {
        assertEquals(AudioReadState.DATA, classifyAudioRead(17))
    }

    @Test fun whisperUsesCanonicalLanguageInsteadOfAndroidLegacyTags() {
        assertEquals("id", normalizeWhisperLanguageTag("in-ID"))
        assertEquals("en", normalizeWhisperLanguageTag("EN_us"))
        assertEquals("auto", normalizeWhisperLanguageTag(" auto "))
        assertNull(normalizeWhisperLanguageTag(" "))
    }
}

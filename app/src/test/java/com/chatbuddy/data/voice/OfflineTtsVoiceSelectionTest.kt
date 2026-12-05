package com.chatbuddy.data.voice

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineTtsVoiceSelectionTest {
    @Test
    fun networkAndNotInstalledVoicesNeverBecomeFallbacks() {
        val network = voice("network", "en-US", network = true)
        val missing = voice("missing", "en-US", installed = false)
        assertNull(selectOfflineTtsVoice(listOf(network, missing), "en"))
        val offline = voice("offline", "en-GB")
        assertEquals(offline, selectOfflineTtsVoice(listOf(network, missing, offline), "en-US"))
        assertNull(selectOfflineTtsVoice(listOf(offline), "id"))
    }

    @Test
    fun explicitRegionWinsRegardlessOfEnumerationOrderOrQuality() {
        val us = voice("us", "en-US", quality = 500)
        val uk = voice("uk", "en-GB", quality = 100)
        assertEquals(uk, selectOfflineTtsVoice(listOf(us, uk), "en-GB"))
        assertEquals(uk, selectOfflineTtsVoice(listOf(uk, us), "en_GB"))
        assertEquals(us, selectOfflineTtsVoice(listOf(uk, us), "en"))
    }

    @Test
    fun indonesianLegacyCodeAndRegionUseSameVoice() {
        val generic = voice("generic", "id")
        val regional = voice("regional", "in-ID")
        val voices = listOf(generic, regional)
        assertEquals(regional, selectOfflineTtsVoice(voices, "id"))
        assertEquals(regional, selectOfflineTtsVoice(voices, "in"))
        assertEquals(regional, selectOfflineTtsVoice(voices, "id-ID"))
        assertEquals(regional, selectOfflineTtsVoice(voices, "in_ID"))
    }

    @Test
    fun scriptAndRegionPreferencesPreserveExplicitChineseSelection() {
        val simplified = voice("simplified", "zh-Hans-CN", quality = 500)
        val traditional = voice("traditional", "zh-Hant-TW", quality = 100)
        assertEquals(traditional, selectOfflineTtsVoice(listOf(simplified, traditional), "zh-Hant-TW"))
    }

    @Test
    fun selectionIsDeterministicForUnorderedVoiceSets() {
        val first = voice("a", "en-US")
        val second = voice("b", "en-US")
        assertEquals(first, selectOfflineTtsVoice(listOf(second, first), "en"))
        assertEquals(first, selectOfflineTtsVoice(listOf(first, second), "en"))
    }

    @Test
    fun invalidAndAutomaticLanguagesAreRejected() {
        for (tag in listOf("", " ", "auto", "und", "en--US", "invalid!")) {
            assertNull(offlineTtsLocale(tag))
            assertNull(selectOfflineTtsVoice(listOf(voice("en", "en-US")), tag))
        }
    }

    private fun voice(
        name: String,
        tag: String,
        network: Boolean = false,
        installed: Boolean = true,
        quality: Int = 100
    ) = OfflineTtsVoice(name, name, Locale.forLanguageTag(tag), network, installed, quality)
}

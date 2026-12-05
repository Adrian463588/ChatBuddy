package com.chatbuddy.ai.voice

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chatbuddy.MainActivity
import com.chatbuddy.data.voice.AndroidOfflineTts
import com.chatbuddy.data.voice.AudioPlaybackGate
import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.usecase.SegmentSpeechUseCase
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses actual Android/native providers. Missing installed voices/models are explicit skips. */
@RunWith(AndroidJUnit4::class)
class VoiceRuntimeTest {
    @Test fun bundledNeuralVadProcessesSilenceWithoutProducingASpeechTurn() {
        val vad = SileroVad(ApplicationProvider.getApplicationContext())
        try {
            assertTrue("Bundled Silero must actually load", vad.ensureLoaded())
            val segmenter = SegmentSpeechUseCase()
            repeat(400) {
                val result = vad.infer(FloatArray(SileroVad.FRAME_SIZE))
                assertTrue("VAD failure must not pretend to be silence", result is AppResult.Success)
                assertNull(segmenter.accept(ShortArray(SileroVad.FRAME_SIZE), (result as AppResult.Success).data))
            }
            assertNull(segmenter.finish())
        } finally { vad.close() }
    }

    @Test fun nativeWhisperDistinguishesSilenceFromDecodeFailure() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = File(context.cacheDir, "chatbuddy-model-cache/$WHISPER_SHA.bin")
        assumeTrue("PENDING: verified Whisper runtime cache is absent", source.isFile)
        withContext(Dispatchers.Default) {
            val checksum = MessageDigest.getInstance("SHA-256")
            source.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    checksum.update(buffer, 0, count)
                }
            }
            assertEquals(WHISPER_SHA, checksum.digest().joinToString("") { "%02x".format(it) })
            assertTrue(WhisperNative.nativeInit())
            assertEquals(0, WhisperNative.nativeLoad(source.absolutePath))
            try {
                val silent = WhisperNative.nativeTranscribe(ShortArray(16_000 * 2), "auto", false, 9_001L)
                assertEquals(WhisperDecodeResult.NO_SPEECH, silent.status)
                val invalid = WhisperNative.nativeTranscribe(ShortArray(16_000), "unsupported-language", false, 9_002L)
                assertEquals(WhisperDecodeResult.ERROR, invalid.status)
                WhisperNative.nativeCancel(9_003L)
                assertEquals(WhisperDecodeResult.CANCELLED,
                    WhisperNative.nativeTranscribe(ShortArray(16_000), "en", false, 9_003L).status)
            } finally { WhisperNative.nativeClose() }
        }
    }

    @Test fun installedEnglishOfflineVoiceCompletesAndStopInterruptsPlayback() = runBlocking<Unit> {
        ActivityScenario.launch(MainActivity::class.java).use {
            val gate = AudioPlaybackGate()
            val tts = AndroidOfflineTts(ApplicationProvider.getApplicationContext(), gate)
            try {
                val readiness = tts.readiness("en")
                assumeTrue("PENDING: no installed offline English voice: $readiness", readiness is AppResult.Success)
                assertTrue(tts.speak("This is a local speech playback test.", "en") is AppResult.Success)
                val speaking = async { tts.speak("This local voice test will be stopped. ".repeat(12), "en") }
                delay(500)
                assertTrue(tts.stop() is AppResult.Success)
                speaking.join()
                assertTrue("Stop must settle the active speak request", speaking.isCompleted)
                Log.i("ChatBuddyVoiceTest", "English offline playback completed; stop settled")
            } finally { tts.close() }
        }
    }

    @Test fun installedIndonesianOfflineVoiceCompletesOrReportsUnavailable() = runBlocking<Unit> {
        ActivityScenario.launch(MainActivity::class.java).use {
            val tts = AndroidOfflineTts(ApplicationProvider.getApplicationContext(), AudioPlaybackGate())
            try {
                val readiness = tts.readiness("id")
                assumeTrue("PENDING: no installed offline Indonesian voice: $readiness", readiness is AppResult.Success)
                assertTrue(tts.speak("Halo. Ini uji suara lokal ChatBuddy.", "id") is AppResult.Success)
                Log.i("ChatBuddyVoiceTest", "Indonesian offline playback completed")
            } finally { tts.close() }
        }
    }

    private companion object {
        const val WHISPER_SHA = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
    }
}

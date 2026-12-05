package com.chatbuddy.ai.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chatbuddy.MainActivity
import com.chatbuddy.data.download.ModelRuntimeCache
import com.chatbuddy.data.download.SafModelStore
import com.chatbuddy.data.model.ModelManifestDataSource
import com.chatbuddy.data.repository.AndroidVoiceRepository
import com.chatbuddy.data.repository.MlKitTranslationRepository
import com.chatbuddy.data.voice.AndroidOfflineTts
import com.chatbuddy.data.voice.AudioPlaybackGate
import com.chatbuddy.domain.model.AppResult
import com.chatbuddy.domain.model.TranslationProviderKind
import com.chatbuddy.domain.model.TranslationRequest
import com.chatbuddy.domain.model.VoiceTranscript
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Actual providers and AudioRecord; does not infer recognition accuracy from lifecycle success. */
@RunWith(AndroidJUnit4::class)
class ConversationPipelineTest {
    @Test fun microphoneFinishesAndRestartsWithoutLosingItsRecorder() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Grant the real runtime permission in the device-test setup. A class-level
        // UIAutomation rule also ran for translation-only tests and contended with
        // other automation clients; inference itself never needs that service.
        assertEquals("Grant RECORD_AUDIO before this physical microphone test",
            PackageManager.PERMISSION_GRANTED,
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO))
        ActivityScenario.launch(MainActivity::class.java).use {
            val store = SafModelStore(context)
            assumeTrue("PENDING: reconnect the model SAF folder", store.hasValidTree())
            val engine = WhisperJniEngine(ModelManifestDataSource(context), store, ModelRuntimeCache(context, store))
            val setup = engine.ensureLoaded()
            assumeTrue("PENDING: verified SAF Whisper model is unavailable: $setup", setup is AppResult.Success)
            val vad = SileroVad(context)
            val gate = AudioPlaybackGate()
            val tts = AndroidOfflineTts(context, gate)
            val repository = AndroidVoiceRepository(context, engine, vad, tts, gate)
            try {
                val listening = CompletableDeferred<Unit>()
                val capturing = launch {
                    repository.transcribe("auto").collect { event ->
                        assertFalse("Microphone must report failures, not pretend to listen", event is VoiceTranscript.Failed)
                        if (event == VoiceTranscript.Listening) listening.complete(Unit)
                    }
                }
                try {
                    withTimeout(15_000) { listening.await() }
                    delay(300)
                    assertTrue(repository.finishTranscription() is AppResult.Success)
                    withTimeout(30_000) { capturing.join() }
                } finally { capturing.cancelAndJoin() }

                val restarted = CompletableDeferred<Unit>()
                val secondCapture = launch {
                    repository.transcribe("id").collect { event ->
                        assertFalse("A stopped session must release the recorder", event is VoiceTranscript.Failed)
                        if (event == VoiceTranscript.Listening) restarted.complete(Unit)
                    }
                }
                try { withTimeout(15_000) { restarted.await() } }
                finally { secondCapture.cancelAndJoin() }
            } finally {
                tts.close()
                vad.close()
                engine.close()
            }
        }
    }

    @Test fun installedLanguagePacksTranslateBothDirectionsWithoutADownloadCall() = runBlocking<Unit> {
        val repository = MlKitTranslationRepository()
        val status = repository.modelStatus("en", "id")
        assumeTrue("PENDING: English and Indonesian offline language packs are absent",
            status is AppResult.Success && status.data.ready)
        for (request in listOf(TranslationRequest("Good morning.", "en", "id"),
            TranslationRequest("Selamat pagi.", "id", "en"))) {
            val result = withTimeout(30_000) { repository.translate(request) }
            assertTrue("Installed models must return a real translation", result is AppResult.Success)
            val translation = (result as AppResult.Success).data
            assertTrue(translation.provider == TranslationProviderKind.ML_KIT_PLAY_SERVICES)
            assertTrue(translation.sourceLanguage == request.sourceLanguage)
            assertTrue(translation.targetLanguage == request.targetLanguage)
            assertTrue(translation.text.isNotBlank())
            assertFalse("Different-language translation must not simply echo the input",
                translation.text.equals(request.text, ignoreCase = true))
        }
    }
}

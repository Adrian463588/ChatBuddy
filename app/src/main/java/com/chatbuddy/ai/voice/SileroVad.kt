package com.chatbuddy.ai.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.chatbuddy.domain.model.AppResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Pinned Silero streaming model, used only by the serialized microphone/VAD owner. */
@Singleton
class SileroVad @Inject constructor(
    @ApplicationContext private val context: Context?
) : Closeable {
    private val environment: OrtEnvironment? by lazy {
        runCatching { OrtEnvironment.getEnvironment() }.getOrNull()
    }
    private var session: OrtSession? = null
    val isReady: Boolean get() = session != null
    private val state = FloatArray(256)
    private val contextSamples = FloatArray(CONTEXT_SIZE)

    @Synchronized
    fun ensureLoaded(modelBytes: ByteArray? = null): Boolean {
        if (isReady) return true
        val env = environment ?: return false
        return try {
            val bytes = modelBytes ?: context?.assets?.open(MODEL_ASSET)?.use { it.readBytes() }
                ?: return false
            val checksum = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (checksum != BUNDLED_SHA256) return false
            val created = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                options.setInterOpNumThreads(1)
                options.addConfigEntry("session.intra_op.allow_spinning", "0")
                env.createSession(bytes, options)
            }
            if (!created.inputNames.containsAll(setOf("input", "state", "sr")) ||
                !created.outputNames.containsAll(setOf("output", "stateN"))
            ) {
                created.close()
                return false
            }
            session = created
            resetState()
            true
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
    }

    fun infer(samples: FloatArray): AppResult<Float> {
        val model = session ?: return AppResult.Error("Voice activity detection is not ready.")
        val env = environment ?: return AppResult.Error("The voice activity runtime is unavailable.")
        if (samples.size != FRAME_SIZE) return AppResult.Error("Voice input has an incomplete audio frame.")
        return try {
            val window = FloatArray(CONTEXT_SIZE + FRAME_SIZE)
            contextSamples.copyInto(window)
            samples.copyInto(window, CONTEXT_SIZE)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(window), longArrayOf(1, window.size.toLong())).use { input ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).use { previous ->
                    // Silero's sample-rate input is a scalar, not an array of length one.
                    OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(SAMPLE_RATE.toLong())), longArrayOf()).use { rate ->
                        model.run(mapOf("input" to input, "state" to previous, "sr" to rate)).use { output ->
                            val probability = (output.get("output").get() as OnnxTensor).floatBuffer.get(0)
                            check(probability.isFinite() && probability in 0f..1f)
                            val nextState = (output.get("stateN").get() as OnnxTensor).floatBuffer
                            check(nextState.remaining() == state.size)
                            nextState.get(state)
                            samples.copyInto(contextSamples, startIndex = samples.size - CONTEXT_SIZE)
                            AppResult.Success(probability)
                        }
                    }
                }
            }
        } catch (error: Exception) {
            AppResult.Error("Voice activity detection failed. Stop and restart the microphone.", error)
        } catch (error: LinkageError) {
            AppResult.Error("The voice activity runtime is unavailable on this device.", error)
        }
    }

    fun resetState() {
        state.fill(0f)
        contextSamples.fill(0f)
    }

    @Synchronized
    override fun close() {
        session?.close()
        session = null
        resetState()
    }

    companion object {
        const val MODEL_ASSET = "silero_vad.onnx"
        const val SAMPLE_RATE = 16_000
        const val FRAME_SIZE = 512
        const val CONTEXT_SIZE = 64
        const val BUNDLED_SHA256 = "1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3"
    }
}

package ai.droidcommand.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** A bounded, in-memory listen-only preview. It is not a carrier attachment or an approval token. */
class LocalVoicePreview internal constructor(private val wav: ByteArray) {
    val mimeType: String get() = "audio/wav"
    val sizeBytes: Int get() = wav.size

    fun copyWavBytes(): ByteArray = wav.copyOf()
}

sealed interface LocalVoicePreviewResult {
    data class Ready(val preview: LocalVoicePreview) : LocalVoicePreviewResult

    enum class Rejected : LocalVoicePreviewResult {
        INVALID_TEXT,
        UNAVAILABLE,
        INVALID_AUDIO,
        TOO_LARGE,
        CANCELLED,
        SYNTHESIS_FAILED,
    }
}

/**
 * Collects PCM only from the caller's explicitly chosen on-device neural engine. There is no system-voice
 * or network fallback. Run on a worker thread and call serially with a synthesizer owned by that worker.
 * The result is for local review only; WAV is deliberately not accepted by the existing MMS handoff.
 */
class LocalVoicePreviewBuilder(private val synthesizer: NeuralSynthesizer) {
    fun build(text: String, maxBytes: Int = MAX_WAV_BYTES, isCancelled: () -> Boolean = { false }): LocalVoicePreviewResult {
        if (text.length > MAX_TEXT_CHARS || text.isBlank()) return LocalVoicePreviewResult.Rejected.INVALID_TEXT
        val limit = maxBytes.coerceAtMost(MAX_WAV_BYTES)
        if (limit < WAV_HEADER_BYTES + PCM_BYTES_PER_SAMPLE) return LocalVoicePreviewResult.Rejected.TOO_LARGE
        fun cancelled() = Thread.currentThread().isInterrupted || isCancelled()

        return try {
            if (cancelled()) return LocalVoicePreviewResult.Rejected.CANCELLED
            if (!synthesizer.available) return LocalVoicePreviewResult.Rejected.UNAVAILABLE
            val sampleRate = synthesizer.sampleRate
            if (sampleRate !in 8_000..48_000) return LocalVoicePreviewResult.Rejected.INVALID_AUDIO
            val wav = ByteBuffer.allocate(limit).order(ByteOrder.LITTLE_ENDIAN)
            wav.position(WAV_HEADER_BYTES)
            var rejected: LocalVoicePreviewResult.Rejected? = null
            synthesizer.synthesize(text) { samples ->
                if (rejected == null) {
                    rejected = when {
                        cancelled() -> LocalVoicePreviewResult.Rejected.CANCELLED
                        samples.size > wav.remaining() / PCM_BYTES_PER_SAMPLE -> LocalVoicePreviewResult.Rejected.TOO_LARGE
                        samples.any { !it.isFinite() || it !in -1f..1f } -> LocalVoicePreviewResult.Rejected.INVALID_AUDIO
                        else -> null
                    }
                    if (rejected == null) {
                        for (sample in samples) {
                            val scale = if (sample < 0f) 32768f else 32767f
                            wav.putShort((sample * scale).roundToInt().toShort())
                        }
                    }
                }
                rejected == null
            }
            val size = wav.position()
            when {
                cancelled() -> LocalVoicePreviewResult.Rejected.CANCELLED
                rejected != null -> checkNotNull(rejected)
                size == WAV_HEADER_BYTES -> LocalVoicePreviewResult.Rejected.INVALID_AUDIO
                else -> {
                    writeHeader(wav, size, sampleRate)
                    LocalVoicePreviewResult.Ready(LocalVoicePreview(wav.array().copyOf(size)))
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            LocalVoicePreviewResult.Rejected.CANCELLED
        } catch (_: Exception) {
            LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED
        } catch (_: LinkageError) {
            LocalVoicePreviewResult.Rejected.SYNTHESIS_FAILED
        }
    }

    private fun writeHeader(wav: ByteBuffer, size: Int, sampleRate: Int) {
        wav.position(0)
        wav.put("RIFF".encodeToByteArray())
        wav.putInt(size - 8)
        wav.put("WAVEfmt ".encodeToByteArray())
        wav.putInt(16)
        wav.putShort(1) // PCM
        wav.putShort(1) // mono
        wav.putInt(sampleRate)
        wav.putInt(sampleRate * PCM_BYTES_PER_SAMPLE)
        wav.putShort(PCM_BYTES_PER_SAMPLE.toShort())
        wav.putShort(16)
        wav.put("data".encodeToByteArray())
        wav.putInt(size - WAV_HEADER_BYTES)
    }

    private companion object {
        const val MAX_TEXT_CHARS = 2_000
        const val MAX_WAV_BYTES = 128 * 1024
        const val WAV_HEADER_BYTES = 44
        const val PCM_BYTES_PER_SAMPLE = 2
    }
}

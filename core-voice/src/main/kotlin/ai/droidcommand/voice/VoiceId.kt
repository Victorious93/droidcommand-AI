package ai.droidcommand.voice

import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.AuditLog
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Optional, default-off, 100% local speaker verification ("Voice ID") for voice commands.
 *
 * Clean-room implementation by Victorious: lightweight deterministic acoustic features computed in pure Kotlin
 * from local PCM (no model download, no network, no cloud call). A voiceprint is the average of per-utterance
 * embeddings: mean and standard deviation of 13 MFCCs over voiced frames, voiced-frame ratio, and the median
 * and spread of the estimated pitch. Matching compares the spectral-envelope shape and pitch against the enrolled profile.
 *
 * Honest limits: this is a lightweight voiceprint, NOT a cryptographic biometric and NOT anti-spoofing or
 * replay-proof — a recording of the enrolled voice can pass. It has been tested only with synthetic waveforms
 * on the JVM, never on a real phone or real voices.
 */

/** Owner choices for Voice ID. OFF by default; [threshold] is the minimum similarity score to accept. */
data class VoiceIdSettings(
    val enabled: Boolean = false,
    val threshold: Float = DEFAULT_THRESHOLD,
) {
    /** Threshold kept inside the safe range; a non-finite value falls back to the default. */
    fun normalized(): VoiceIdSettings = copy(
        threshold = if (threshold.isFinite()) threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD) else DEFAULT_THRESHOLD,
    )

    companion object {
        const val DEFAULT_THRESHOLD = 0.80f

        /** Below this, unrelated voices pass too easily, so it is not offered. */
        const val MIN_THRESHOLD = 0.60f
        const val MAX_THRESHOLD = 0.995f

        /**
         * Settings as they may take effect after a settings backup is restored: Voice ID is always switched OFF
         * by a restore. Turning it on again needs an explicit choice, and it still fails closed without a valid
         * local profile.
         */
        fun restored(saved: VoiceIdSettings): VoiceIdSettings = saved.normalized().copy(enabled = false)
    }
}

/** Mono PCM in [-1, 1] with its sample rate. Never stored by Voice ID; only the compact embedding is kept. */
class PcmClip(val samples: FloatArray, val sampleRate: Int)

/** Supplies the audio of the utterance that produced the latest transcript, or null when none was captured. */
fun interface UtteranceAudioSource {
    fun takeUtterance(): PcmClip?
}

/** The compact local voiceprint: a unit-length embedding plus how many enrollment samples formed it. */
class VoiceprintProfile(embedding: FloatArray, val sampleCount: Int) {
    val embedding: FloatArray = embedding.copyOf()

    val isValid: Boolean
        get() = sampleCount > 0 && embedding.size == VoiceFeaturesExtractor.EMBEDDING_SIZE &&
            embedding.all { it.isFinite() } && VoiceFeaturesExtractor.shapeSpread(embedding) > 1e-6f
}

enum class VoiceIdReason {
    /** Voice ID is off: the command proceeds exactly as before. */
    DISABLED_PASS_THROUGH,
    MATCH,
    NOT_ENROLLED,
    NO_AUDIO,
    AUDIO_TOO_SHORT,
    AUDIO_INVALID,
    AUDIO_TOO_QUIET,
    BELOW_THRESHOLD,
    PROFILE_INVALID,
    ERROR,
}

data class VoiceIdDecision(
    val allowed: Boolean,
    val reason: VoiceIdReason,
    /** Cosine similarity when one was computed, otherwise null. */
    val similarity: Float? = null,
) {
    /** User-presentable status; never contains audio or transcript text. */
    val status: String
        get() = when (reason) {
            VoiceIdReason.DISABLED_PASS_THROUGH, VoiceIdReason.MATCH -> ""
            VoiceIdReason.NOT_ENROLLED -> "Voice ID is on but no voice is enrolled. Voice command blocked. Enroll your voice or turn Voice ID off."
            VoiceIdReason.NO_AUDIO -> "Voice ID could not check this command because no audio was captured. Voice command blocked."
            VoiceIdReason.AUDIO_TOO_SHORT -> "Voice ID: the audio was too short to check. Voice command blocked."
            VoiceIdReason.AUDIO_INVALID -> "Voice ID: the audio could not be read. Voice command blocked."
            VoiceIdReason.AUDIO_TOO_QUIET -> "Voice ID: the audio was too quiet to check. Voice command blocked."
            VoiceIdReason.BELOW_THRESHOLD -> "Voice ID: this voice did not match the enrolled voice. Voice command blocked."
            VoiceIdReason.PROFILE_INVALID -> "Voice ID: the saved voiceprint is damaged. Voice command blocked. Clear it and enroll again."
            VoiceIdReason.ERROR -> "Voice ID could not check this command. Voice command blocked."
        }
}

sealed class EnrollmentResult {
    data class Enrolled(val sampleCount: Int) : EnrollmentResult()

    data class Rejected(val reason: String) : EnrollmentResult()
}

/** Stores only the compact profile. */
interface VoiceprintStore {
    /** The stored profile, or null when none. A damaged stored profile is returned as an invalid profile. */
    fun load(): VoiceprintProfile?

    fun save(profile: VoiceprintProfile)

    fun clear()
}

class InMemoryVoiceprintStore(private var current: VoiceprintProfile? = null) : VoiceprintStore {
    override fun load(): VoiceprintProfile? = current

    override fun save(profile: VoiceprintProfile) {
        current = profile
    }

    override fun clear() {
        current = null
    }
}

/** Text codec for the compact profile. */
object VoiceprintCodec {
    private const val HEADER = "voiceid-v1"

    fun encode(profile: VoiceprintProfile): String =
        HEADER + " " + profile.sampleCount + " " + profile.embedding.joinToString(" ") { it.toString() }

    /** Null when [text] is not a well-formed profile. */
    fun decode(text: String): VoiceprintProfile? {
        val parts = text.trim().split(Regex("\\s+"))
        if (parts.size != 2 + VoiceFeaturesExtractor.EMBEDDING_SIZE || parts[0] != HEADER) return null
        val count = parts[1].toIntOrNull() ?: return null
        val values = FloatArray(VoiceFeaturesExtractor.EMBEDDING_SIZE)
        for (i in values.indices) {
            values[i] = parts[i + 2].toFloatOrNull() ?: return null
        }
        val profile = VoiceprintProfile(values, count)
        return if (profile.isValid) profile else null
    }
}

/**
 * File-backed [VoiceprintStore]. Writes atomically through a temp file. A file that exists but cannot be read
 * or decoded loads as an INVALID profile (sampleCount 0), so an enabled gate fails closed with a clear status
 * instead of treating damage as "not enrolled" silently... it is still blocked either way.
 */
class FileVoiceprintStore(private val file: File) : VoiceprintStore {
    @Synchronized
    override fun load(): VoiceprintProfile? {
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return VoiceprintProfile(FloatArray(0), 0)
        return VoiceprintCodec.decode(text) ?: VoiceprintProfile(FloatArray(0), 0)
    }

    @Synchronized
    override fun save(profile: VoiceprintProfile) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(VoiceprintCodec.encode(profile))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    @Synchronized
    override fun clear() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }
}

/** Deterministic local feature extraction: framing, log-mel energies, MFCC, pitch by autocorrelation. */
object VoiceFeaturesExtractor {
    const val MFCC_COUNT = 13
    const val EMBEDDING_SIZE = MFCC_COUNT * 2 + 3
    const val MIN_SECONDS = 0.6
    private const val MEL_BANDS = 26
    private const val MIN_PITCH_HZ = 60.0
    private const val MAX_PITCH_HZ = 400.0

    sealed class Extraction {
        data class Ok(val embedding: FloatArray) : Extraction()

        data class Bad(val reason: VoiceIdReason) : Extraction()
    }

    fun norm(v: FloatArray): Float = sqrt(v.fold(0.0) { acc, x -> acc + x.toDouble() * x }).toFloat()

    fun extract(clip: PcmClip?): Extraction {
        if (clip == null || clip.samples.isEmpty()) return Extraction.Bad(VoiceIdReason.NO_AUDIO)
        val rate = clip.sampleRate
        if (rate < 8_000 || rate > 48_000) return Extraction.Bad(VoiceIdReason.AUDIO_INVALID)
        val x = clip.samples
        if (x.any { !it.isFinite() }) return Extraction.Bad(VoiceIdReason.AUDIO_INVALID)
        if (x.size < (MIN_SECONDS * rate).toInt()) return Extraction.Bad(VoiceIdReason.AUDIO_TOO_SHORT)
        var energy = 0.0
        for (s in x) energy += s.toDouble() * s
        val rms = sqrt(energy / x.size)
        if (rms < 0.005) return Extraction.Bad(VoiceIdReason.AUDIO_TOO_QUIET)

        val frameLen = rate * 25 / 1000
        val hop = rate * 10 / 1000
        val fftSize = Integer.highestOneBit(frameLen - 1) * 2
        val window = DoubleArray(frameLen) { 0.54 - 0.46 * cos(2.0 * PI * it / (frameLen - 1)) }
        val filters = melFilterbank(rate, fftSize)
        val frames = ArrayList<DoubleArray>()
        val frameRms = ArrayList<Double>()
        val pitches = ArrayList<Double>()
        var start = 0
        while (start + frameLen <= x.size) {
            var e = 0.0
            val buf = DoubleArray(fftSize)
            var prev = if (start > 0) x[start - 1].toDouble() else x[start].toDouble()
            for (i in 0 until frameLen) {
                val cur = x[start + i].toDouble()
                e += cur * cur
                buf[i] = (cur - 0.97 * prev) * window[i]
                prev = cur
            }
            frameRms += sqrt(e / frameLen)
            val re = buf
            val im = DoubleArray(fftSize)
            fft(re, im)
            val power = DoubleArray(fftSize / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
            val bands = DoubleArray(MEL_BANDS) { b ->
                var sum = 0.0
                for ((bin, w) in filters[b]) sum += power[bin] * w
                sum
            }
            // Spectral floor: bands more than 40 dB below the frame's strongest band are lifted to that floor, so
            // deep gaps between harmonics do not swing wildly with small amounts of background noise.
            val floor = (bands.maxOrNull() ?: 0.0) * 1e-4
            val mel = DoubleArray(MEL_BANDS) { ln(maxOf(bands[it], floor) + 1e-12) }
            frames += dct(mel, MFCC_COUNT)
            pitches += pitch(x, start, frameLen, rate)
            start += hop
        }
        if (frames.isEmpty()) return Extraction.Bad(VoiceIdReason.AUDIO_TOO_SHORT)
        val peak = frameRms.max()
        val voicedIdx = frameRms.indices.filter { frameRms[it] >= peak * 0.1 }
        if (voicedIdx.size < 10) return Extraction.Bad(VoiceIdReason.AUDIO_TOO_QUIET)

        val out = FloatArray(EMBEDDING_SIZE)
        for (c in 0 until MFCC_COUNT) {
            val vals = voicedIdx.map { frames[it][c] }
            val mean = vals.average()
            val sd = sqrt(vals.fold(0.0) { a, v -> a + (v - mean) * (v - mean) } / vals.size)
            out[c] = mean.toFloat()
            out[MFCC_COUNT + c] = sd.toFloat()
        }
        out[MFCC_COUNT * 2] = voicedIdx.size.toFloat() / frames.size
        val voicedPitches = voicedIdx.map { pitches[it] }.filter { it > 0.0 }.sorted()
        if (voicedPitches.isNotEmpty()) {
            val median = voicedPitches[voicedPitches.size / 2]
            val spread = sqrt(voicedPitches.fold(0.0) { a, v -> a + (v - median) * (v - median) } / voicedPitches.size)
            out[MFCC_COUNT * 2 + 1] = (median / 100.0).toFloat()
            out[MFCC_COUNT * 2 + 2] = (spread / 100.0).toFloat()
        }
        // Standardize scale across dimensions is not needed for cosine; guard finiteness.
        if (out.any { !it.isFinite() }) return Extraction.Bad(VoiceIdReason.AUDIO_INVALID)
        return Extraction.Ok(out)
    }

    /** Spread of MFCC means c1..c12; near zero means no usable spectral shape. */
    fun shapeSpread(v: FloatArray): Float {
        if (v.size != EMBEDDING_SIZE) return 0f
        val mean = (1 until MFCC_COUNT).map { v[it].toDouble() }.average()
        return sqrt((1 until MFCC_COUNT).fold(0.0) { a, i -> a + (v[i] - mean) * (v[i] - mean) } / (MFCC_COUNT - 1)).toFloat()
    }

    /**
     * Similarity in about [-1, 1]: Pearson correlation of the MFCC means c1..c12 (spectral-envelope shape,
     * independent of loudness), multiplied by a pitch-agreement factor exp(-|ln(p1/p2)| / 0.25).
     */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != EMBEDDING_SIZE || b.size != EMBEDDING_SIZE) return -1f
        val ma = (1 until MFCC_COUNT).map { a[it].toDouble() }.average()
        val mb = (1 until MFCC_COUNT).map { b[it].toDouble() }.average()
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 1 until MFCC_COUNT) {
            dot += (a[i] - ma) * (b[i] - mb)
            na += (a[i] - ma) * (a[i] - ma)
            nb += (b[i] - mb) * (b[i] - mb)
        }
        if (na <= 0.0 || nb <= 0.0) return -1f
        val shape = dot / (sqrt(na) * sqrt(nb))
        val pa = a[MFCC_COUNT * 2 + 1].toDouble()
        val pb = b[MFCC_COUNT * 2 + 1].toDouble()
        val pitchFactor = if (pa > 0.0 && pb > 0.0) kotlin.math.exp(-kotlin.math.abs(ln(pa / pb)) / 0.25) else 1.0
        return (shape * pitchFactor).toFloat()
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return -1f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            na += a[i].toDouble() * a[i]
            nb += b[i].toDouble() * b[i]
        }
        if (na == 0.0 || nb == 0.0) return -1f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    private fun pitch(x: FloatArray, start: Int, len: Int, rate: Int): Double {
        val minLag = (rate / MAX_PITCH_HZ).toInt()
        val maxLag = (rate / MIN_PITCH_HZ).toInt().coerceAtMost(len - 1)
        var zero = 0.0
        for (i in 0 until len) zero += x[start + i].toDouble() * x[start + i]
        if (zero <= 0.0) return 0.0
        var bestLag = -1
        var best = 0.0
        for (lag in minLag..maxLag) {
            var sum = 0.0
            for (i in 0 until len - lag) sum += x[start + i].toDouble() * x[start + i + lag]
            val r = sum / zero
            if (r > best) {
                best = r
                bestLag = lag
            }
        }
        return if (bestLag > 0 && best > 0.3) rate.toDouble() / bestLag else 0.0
    }

    private fun melFilterbank(rate: Int, fftSize: Int): Array<List<Pair<Int, Double>>> {
        fun hzToMel(hz: Double) = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double) = 700.0 * (Math.pow(10.0, mel / 2595.0) - 1.0)
        val low = hzToMel(80.0)
        val high = hzToMel(rate / 2.0)
        val points = DoubleArray(MEL_BANDS + 2) { melToHz(low + (high - low) * it / (MEL_BANDS + 1)) }
        val bins = IntArray(MEL_BANDS + 2) { ((fftSize + 1) * points[it] / rate).toInt().coerceIn(0, fftSize / 2) }
        return Array(MEL_BANDS) { m ->
            val list = ArrayList<Pair<Int, Double>>()
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            for (k in left until center) if (center > left) list += k to (k - left).toDouble() / (center - left)
            for (k in center..right) if (right > center) list += k to (right - k).toDouble() / (right - center)
            list
        }
    }

    private fun dct(input: DoubleArray, count: Int): DoubleArray =
        DoubleArray(count) { k ->
            var sum = 0.0
            for (n in input.indices) sum += input[n] * cos(PI * k * (n + 0.5) / input.size)
            sum
        }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]
                re[i] = re[j]
                re[j] = tr
                val ti = im[i]
                im[i] = im[j]
                im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Enrollment, clearing and the fail-closed decision. Settings are read on every decision through
 * [settings], so turning Voice ID off takes effect at once.
 *
 * When enabled: no profile, damaged profile, missing/short/corrupt/quiet audio, a similarity below the
 * threshold, or any internal error all REJECT. Every enabled decision is written to [audit] as a redacted
 * line (reason and similarity only — never audio, never the transcript).
 */
class VoiceIdManager(
    private val store: VoiceprintStore,
    private val settings: () -> VoiceIdSettings,
    private val audit: AuditLog? = null,
) {
    fun isEnrolled(): Boolean = runCatching { store.load()?.isValid == true }.getOrDefault(false)

    /** Enrolls from several local samples. Needs at least [MIN_ENROLL_SAMPLES] usable samples; otherwise nothing is saved. */
    fun enroll(samples: List<PcmClip>): EnrollmentResult {
        if (samples.size < MIN_ENROLL_SAMPLES) return EnrollmentResult.Rejected("Record at least $MIN_ENROLL_SAMPLES voice samples to enroll.")
        val embeddings = ArrayList<FloatArray>()
        for ((i, clip) in samples.withIndex()) {
            when (val e = VoiceFeaturesExtractor.extract(clip)) {
                is VoiceFeaturesExtractor.Extraction.Ok -> embeddings += e.embedding
                is VoiceFeaturesExtractor.Extraction.Bad -> return EnrollmentResult.Rejected("Voice sample " + (i + 1) + " could not be used (" + e.reason.name.lowercase().replace('_', ' ') + "). Nothing was saved.")
            }
        }
        val avg = FloatArray(VoiceFeaturesExtractor.EMBEDDING_SIZE)
        for (e in embeddings) for (i in avg.indices) avg[i] += e[i] / embeddings.size
        if (avg.any { !it.isFinite() } || VoiceFeaturesExtractor.shapeSpread(avg) <= 1e-6f) {
            return EnrollmentResult.Rejected("The voice samples could not be turned into a voiceprint. Nothing was saved.")
        }
        val profile = VoiceprintProfile(avg, embeddings.size)
        return try {
            store.save(profile)
            auditRecord(AuditEventType.SETTINGS_CHANGED, "enrolled samples=" + embeddings.size)
            EnrollmentResult.Enrolled(embeddings.size)
        } catch (ex: Exception) {
            EnrollmentResult.Rejected("The voiceprint could not be saved. Nothing was changed.")
        }
    }

    /** Removes the stored profile. If Voice ID stays enabled, every command is then blocked (not enrolled). */
    fun clear() {
        store.clear()
        auditRecord(AuditEventType.SETTINGS_CHANGED, "cleared")
    }

    /** Decides whether a voice command from [audio] may proceed. */
    fun check(audio: PcmClip?): VoiceIdDecision {
        val s = try {
            settings().normalized()
        } catch (e: Exception) {
            return VoiceIdDecision(false, VoiceIdReason.ERROR).also { log(it) }
        }
        if (!s.enabled) return VoiceIdDecision(true, VoiceIdReason.DISABLED_PASS_THROUGH)
        val decision = try {
            decide(audio, s.threshold)
        } catch (e: Exception) {
            VoiceIdDecision(false, VoiceIdReason.ERROR)
        }
        log(decision)
        return decision
    }

    private fun decide(audio: PcmClip?, threshold: Float): VoiceIdDecision {
        val profile = store.load() ?: return VoiceIdDecision(false, VoiceIdReason.NOT_ENROLLED)
        if (!profile.isValid) return VoiceIdDecision(false, VoiceIdReason.PROFILE_INVALID)
        val embedding = when (val e = VoiceFeaturesExtractor.extract(audio)) {
            is VoiceFeaturesExtractor.Extraction.Bad -> return VoiceIdDecision(false, e.reason)
            is VoiceFeaturesExtractor.Extraction.Ok -> e.embedding
        }
        val sim = VoiceFeaturesExtractor.similarity(embedding, profile.embedding)
        if (!sim.isFinite()) return VoiceIdDecision(false, VoiceIdReason.ERROR)
        return if (sim >= threshold) VoiceIdDecision(true, VoiceIdReason.MATCH, sim) else VoiceIdDecision(false, VoiceIdReason.BELOW_THRESHOLD, sim)
    }

    private fun log(d: VoiceIdDecision) {
        val sim = d.similarity?.let { " similarity=" + (Math.round(it * 1000.0) / 1000.0) } ?: ""
        auditRecord(if (d.allowed) AuditEventType.ACCESS_GRANTED else AuditEventType.ACCESS_DENIED, d.reason.name.lowercase() + sim)
    }

    private fun auditRecord(type: AuditEventType, detail: String) {
        try {
            audit?.record(AuditEvent(type, "voice-id", detail))
        } catch (_: Exception) {
        }
    }

    companion object {
        const val MIN_ENROLL_SAMPLES = 2
    }
}

package ai.droidcommand.voice

import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditLog
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceIdTest {
    private val rate = 16_000
    private val speakerA = doubleArrayOf(500.0, 1500.0, 2500.0)
    private val speakerB = doubleArrayOf(800.0, 2000.0, 3000.0)
    private val speakerC = doubleArrayOf(300.0, 2200.0, 2800.0)

    /** Synthetic voiced waveform: harmonics of [f0] shaped by [formants], optional light noise, scaled to [gain] RMS. */
    private fun voice(f0: Double, formants: DoubleArray, seconds: Double = 1.5, noise: Double = 0.0, gain: Double = 0.1, seed: Long = 3): PcmClip {
        val n = (seconds * rate).toInt()
        val rnd = java.util.Random(seed)
        val out = FloatArray(n) { i ->
            val t = i.toDouble() / rate
            var v = 0.0
            for (h in 1..30) {
                val fh = f0 * h
                if (fh > rate / 2.0) break
                var amp = 1.0 / h
                for (fm in formants) amp *= 1.0 / (1.0 + (fh - fm).pow(2) / 150.0.pow(2)) * 3 + 0.05
                v += amp * sin(2 * PI * fh * t + h)
            }
            (0.2 * v).toFloat()
        }
        val rms = kotlin.math.sqrt(out.fold(0.0) { a, v -> a + v * v } / out.size)
        for (i in out.indices) out[i] = (out[i] / rms * gain + noise * gain * (rnd.nextDouble() - 0.5) * 3.46).toFloat()
        return PcmClip(out, rate)
    }

    private class RecordingAudit : AuditLog {
        val events = mutableListOf<AuditEvent>()

        override fun record(event: AuditEvent): Boolean {
            events += event
            return true
        }
    }

    private fun manager(store: VoiceprintStore = InMemoryVoiceprintStore(), enabled: Boolean, audit: AuditLog? = null, threshold: Float = VoiceIdSettings.DEFAULT_THRESHOLD) =
        VoiceIdManager(store, { VoiceIdSettings(enabled = enabled, threshold = threshold) }, audit)

    private fun enrolled(enabled: Boolean = true, audit: AuditLog? = null): Pair<VoiceIdManager, VoiceprintStore> {
        val store = InMemoryVoiceprintStore()
        val m = manager(store, enabled, audit)
        val r = m.enroll(listOf(voice(110.0, speakerA), voice(114.0, speakerA, noise = 0.01), voice(108.0, speakerA, gain = 0.2)))
        assertIs<EnrollmentResult.Enrolled>(r)
        return m to store
    }

    @Test
    fun voice_id_is_off_by_default() {
        assertFalse(VoiceSettings().voiceId.enabled)
        assertEquals(VoiceIdSettings.DEFAULT_THRESHOLD, VoiceSettings().voiceId.threshold)
    }

    @Test
    fun default_off_passes_through_without_audio_or_profile_and_logs_nothing() {
        val audit = RecordingAudit()
        val m = manager(enabled = false, audit = audit)
        val d = m.check(null)
        assertTrue(d.allowed)
        assertEquals(VoiceIdReason.DISABLED_PASS_THROUGH, d.reason)
        assertTrue(m.check(PcmClip(FloatArray(0), rate)).allowed)
        assertTrue(audit.events.isEmpty())
    }

    @Test
    fun enrollment_needs_several_usable_samples() {
        val m = manager(enabled = true)
        assertIs<EnrollmentResult.Rejected>(m.enroll(listOf(voice(110.0, speakerA))))
        assertIs<EnrollmentResult.Rejected>(m.enroll(listOf(voice(110.0, speakerA), voice(110.0, speakerA, seconds = 0.2))))
        assertFalse(m.isEnrolled())
        assertIs<EnrollmentResult.Enrolled>(m.enroll(listOf(voice(110.0, speakerA), voice(113.0, speakerA))))
        assertTrue(m.isEnrolled())
    }

    @Test
    fun matching_enrolled_speaker_passes() {
        val (m, _) = enrolled()
        for (clip in listOf(voice(110.0, speakerA), voice(115.0, speakerA), voice(112.0, speakerA, noise = 0.02), voice(110.0, speakerA, gain = 0.3))) {
            val d = m.check(clip)
            assertTrue(d.allowed, "expected match, got " + d.reason + " " + d.similarity)
            assertEquals(VoiceIdReason.MATCH, d.reason)
        }
    }

    @Test
    fun non_matching_speaker_fails_closed() {
        val (m, _) = enrolled()
        for (clip in listOf(voice(210.0, speakerB), voice(140.0, speakerC), voice(120.0, speakerA), voice(170.0, doubleArrayOf(600.0, 1200.0, 2600.0)))) {
            val d = m.check(clip)
            assertFalse(d.allowed, "expected reject, got similarity " + d.similarity)
            assertEquals(VoiceIdReason.BELOW_THRESHOLD, d.reason)
            assertTrue(d.status.contains("blocked"))
        }
    }

    @Test
    fun stricter_threshold_is_configurable_and_clamped() {
        assertEquals(VoiceIdSettings.MAX_THRESHOLD, VoiceIdSettings(threshold = 5f).normalized().threshold)
        assertEquals(VoiceIdSettings.MIN_THRESHOLD, VoiceIdSettings(threshold = 0.1f).normalized().threshold)
        assertEquals(VoiceIdSettings.DEFAULT_THRESHOLD, VoiceIdSettings(threshold = Float.NaN).normalized().threshold)
    }

    @Test
    fun enabled_but_unenrolled_fails_closed() {
        val m = manager(enabled = true)
        val d = m.check(voice(110.0, speakerA))
        assertFalse(d.allowed)
        assertEquals(VoiceIdReason.NOT_ENROLLED, d.reason)
        assertTrue(d.status.contains("no voice is enrolled"))
    }

    @Test
    fun empty_short_corrupt_or_quiet_audio_fails_closed() {
        val (m, _) = enrolled()
        assertEquals(VoiceIdReason.NO_AUDIO, m.check(null).reason)
        assertEquals(VoiceIdReason.NO_AUDIO, m.check(PcmClip(FloatArray(0), rate)).reason)
        assertEquals(VoiceIdReason.AUDIO_TOO_SHORT, m.check(voice(110.0, speakerA, seconds = 0.2)).reason)
        val nan = voice(110.0, speakerA).samples.copyOf().also { it[100] = Float.NaN }
        assertEquals(VoiceIdReason.AUDIO_INVALID, m.check(PcmClip(nan, rate)).reason)
        assertEquals(VoiceIdReason.AUDIO_INVALID, m.check(PcmClip(voice(110.0, speakerA).samples, 1000)).reason)
        assertEquals(VoiceIdReason.AUDIO_TOO_QUIET, m.check(PcmClip(FloatArray(rate), rate)).reason)
        for (d in listOf(m.check(null), m.check(PcmClip(nan, rate)))) assertFalse(d.allowed)
    }

    @Test
    fun clear_removes_profile_and_fails_closed_while_still_enabled() {
        val (m, store) = enrolled()
        assertTrue(m.check(voice(110.0, speakerA)).allowed)
        m.clear()
        assertNull(store.load())
        assertFalse(m.isEnrolled())
        val d = m.check(voice(110.0, speakerA))
        assertFalse(d.allowed)
        assertEquals(VoiceIdReason.NOT_ENROLLED, d.reason)
    }

    @Test
    fun persistence_round_trip_and_damaged_profile_fails_closed() {
        val dir = Files.createTempDirectory("voiceid").toFile()
        try {
            val file = File(dir, "voiceprint.txt")
            val store = FileVoiceprintStore(file)
            assertNull(store.load())
            val m = manager(store, enabled = true)
            assertIs<EnrollmentResult.Enrolled>(m.enroll(listOf(voice(110.0, speakerA), voice(113.0, speakerA))))
            val saved = assertNotNull(store.load())
            val reloaded = assertNotNull(FileVoiceprintStore(file).load())
            assertEquals(saved.sampleCount, reloaded.sampleCount)
            assertTrue(saved.embedding.contentEquals(reloaded.embedding))
            assertTrue(manager(FileVoiceprintStore(file), enabled = true).check(voice(111.0, speakerA)).allowed)
            assertFalse(manager(FileVoiceprintStore(file), enabled = true).check(voice(210.0, speakerB)).allowed)
            // The stored file holds only the compact profile, never audio.
            assertTrue(file.length() < 2048)
            file.writeText("voiceid-v1 garbage")
            val damaged = manager(FileVoiceprintStore(file), enabled = true).check(voice(110.0, speakerA))
            assertFalse(damaged.allowed)
            assertEquals(VoiceIdReason.PROFILE_INVALID, damaged.reason)
            FileVoiceprintStore(file).clear()
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun audit_log_is_redacted() {
        val audit = RecordingAudit()
        val (m, _) = enrolled(audit = audit)
        m.check(voice(110.0, speakerA))
        m.check(voice(210.0, speakerB))
        m.check(null)
        val decisions = audit.events.filter { it.subject == "voice-id" }
        assertTrue(decisions.any { it.detail.startsWith("match similarity=") })
        assertTrue(decisions.any { it.detail.startsWith("below_threshold similarity=") })
        assertTrue(decisions.any { it.detail == "no_audio" })
        for (e in decisions) assertTrue(e.detail.matches(Regex("(enrolled samples=[0-9]+|cleared|[a-z_]+( similarity=-?[0-9.]+)?)")), e.detail)
    }

    @Test
    fun restoring_a_settings_backup_turns_voice_id_off() {
        val saved = VoiceSettings(voiceId = VoiceIdSettings(enabled = true, threshold = 0.85f))
        val restored = saved.restoredFromBackup()
        assertFalse(restored.voiceId.enabled)
        assertEquals(0.85f, restored.voiceId.threshold)
    }

    // ---- pipeline wiring through VoiceController ----

    private class FakeStt : SpeechToText {
        var listener: ((SttEvent) -> Unit)? = null
        override val available = true
        override fun start(listener: (SttEvent) -> Unit) {
            this.listener = listener
        }
        override fun stop() = Unit
    }

    private class FakeTts : TextToSpeechEngine {
        override val available = true
        override fun speak(text: String, onDone: (Boolean) -> Unit) = onDone(true)
        override fun stop() = Unit
    }

    private fun runPipeline(gate: VoiceIdManager?, audio: PcmClip?): Pair<List<String>, VoiceState> {
        val stt = FakeStt()
        var state = VoiceState()
        val controller = VoiceController(stt, FakeTts(), gate, audio?.let { UtteranceAudioSource { it } }) { state = it }
        val got = mutableListOf<String>()
        controller.startListening(true) { got += it }
        stt.listener!!.invoke(SttEvent.Final("open settings"))
        return got to state
    }

    @Test
    fun pipeline_without_gate_or_with_voice_id_off_delivers_transcript_unchanged() {
        assertEquals(listOf("open settings"), runPipeline(null, null).first)
        assertEquals(listOf("open settings"), runPipeline(manager(enabled = false), null).first)
    }

    @Test
    fun pipeline_with_voice_id_on_delivers_only_matching_voice() {
        val (m, _) = enrolled()
        assertEquals(listOf("open settings"), runPipeline(m, voice(111.0, speakerA)).first)
        val other = runPipeline(m, voice(210.0, speakerB))
        assertTrue(other.first.isEmpty())
        assertTrue(other.second.error!!.contains("did not match"))
        val none = runPipeline(m, null)
        assertTrue(none.first.isEmpty())
        assertTrue(none.second.error!!.contains("no audio"))
    }
}

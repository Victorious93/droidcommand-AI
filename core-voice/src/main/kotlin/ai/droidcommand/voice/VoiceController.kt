package ai.droidcommand.voice

data class VoiceState(
    val listening: Boolean = false,
    val speaking: Boolean = false,
    /** Interim transcript while [listening]; empty otherwise. */
    val partial: String = "",
    /** Last voice problem, user-presentable. Voice trouble never throws into the chat flow. */
    val error: String? = null,
)

/**
 * Owns one STT and one TTS engine and the state the chat UI shows. Every failure path (permission denied,
 * engine unavailable, engine throwing) degrades to a [VoiceState.error] message and silence — chat itself
 * is never affected. Microphone permission is the caller's to obtain; it is passed in per call because
 * this module has no Android types, and a denial is just `micPermitted = false`.
 *
 * Engine callbacks may arrive on any thread; state is updated under a lock and [onState] is called with an
 * immutable snapshot.
 */
class VoiceController(
    private val stt: SpeechToText,
    private val tts: TextToSpeechEngine,
    /**
     * Optional local Voice ID gate. Null (the default) or a disabled Voice ID leaves every transcript exactly as
     * before. When enabled, a final transcript reaches [onTranscript] only if the gate allows the utterance audio.
     */
    private val speakerGate: VoiceIdManager? = null,
    /** Audio of the utterance behind the latest transcript; null means no audio was captured (fails closed when enabled). */
    private val utteranceAudio: UtteranceAudioSource? = null,
    private val onState: (VoiceState) -> Unit,
) {
    private val lock = Any()
    private var state = VoiceState()
    private var session = 0L
    private var speech = 0L

    /** Current state, for callers (e.g. the wake-word controller) that decide based on it. */
    fun snapshot(): VoiceState = synchronized(lock) { state }

    val sttAvailable: Boolean get() = stt.available
    val ttsAvailable: Boolean get() = tts.available

    /**
     * Starts one listening session; [onTranscript] gets the final non-blank transcript. Stops any speech
     * first so the recognizer does not hear the assistant. A second call while listening is ignored.
     */
    fun startListening(micPermitted: Boolean, onTranscript: (String) -> Unit) {
        if (!micPermitted) return fail("Microphone permission denied. Allow it in system settings to dictate.")
        if (!stt.available) return fail("Speech recognition is not available on this device.")
        synchronized(lock) {
            if (state.listening) return
            val mine = ++session
            stopSpeaking()
            if (mine != session) return
            update { it.copy(listening = true, partial = "", error = null) }
            if (mine != session) return
            try {
                stt.start { event -> handle(mine, event, onTranscript) }
            } catch (e: Exception) {
                if (mine == session) {
                    session += 1
                    update { it.copy(listening = false, partial = "", error = "Could not start listening: ${e.message ?: e.javaClass.simpleName}") }
                }
            }
        }
    }

    /** Finish dictation normally; the recognizer may still return a final transcript. */
    fun stopListening() {
        try {
            stt.stop()
        } catch (_: Exception) {
        }
    }

    /** End this voice interaction without accepting any more results from it. */
    fun cancelListening() {
        synchronized(lock) {
            session += 1
            try {
                stt.cancel()
            } catch (_: Exception) {
            }
            update { it.copy(listening = false, partial = "") }
        }
    }

    /** Auto-speak hook: speaks [reply] only when [mode] is [SpeakMode.AUTO]. */
    fun onReply(reply: String, mode: SpeakMode) {
        if (mode == SpeakMode.AUTO) speak(reply)
    }

    /** Speaks [reply] now (tap-to-speak, or auto). Replaces any speech in progress. */
    fun speak(reply: String) {
        if (!tts.available) return fail("Text-to-speech is not available on this device.")
        val text = SpeechText.clean(reply)
        if (text.isEmpty()) return
        synchronized(lock) {
            val mine = ++speech
            stopEngineSpeech()
            if (mine != speech) return
            update { it.copy(speaking = true, error = null) }
            // A synchronous observer may end or replace this utterance before engine start.
            if (mine != speech) return
            try {
                tts.speak(text) done@{ ok ->
                    synchronized(lock) {
                        if (mine != speech) return@done
                        speech += 1
                        update { it.copy(speaking = false, error = if (ok) it.error else "Speech failed.") }
                    }
                }
            } catch (e: Exception) {
                if (mine == speech) {
                    speech += 1
                    update { it.copy(speaking = false, error = "Could not speak: ${e.message ?: e.javaClass.simpleName}") }
                }
            }
        }
    }

    fun stopSpeaking() {
        synchronized(lock) {
            val mine = ++speech
            stopEngineSpeech()
            if (mine == speech) update { it.copy(speaking = false) }
        }
    }

    private fun stopEngineSpeech() {
        try {
            tts.stop()
        } catch (_: Exception) {
        }
    }

    /** Null when no gate is wired. Runs outside the state lock's critical section of engine callbacks safely. */
    private fun speakerDecision(): VoiceIdDecision? {
        val gate = speakerGate ?: return null
        return try {
            val audio = try {
                utteranceAudio?.takeUtterance()
            } catch (_: Exception) {
                null
            }
            gate.check(audio)
        } catch (_: Exception) {
            VoiceIdDecision(false, VoiceIdReason.ERROR)
        }
    }

    fun clearError() = update { it.copy(error = null) }

    private fun handle(mine: Long, event: SttEvent, onTranscript: (String) -> Unit) {
        synchronized(lock) {
            if (mine != session || !state.listening) return
            when (event) {
                is SttEvent.Partial -> update { it.copy(partial = event.text) }
                is SttEvent.Final -> {
                    val completed = ++session
                    update { it.copy(listening = false, partial = "") }
                    if (session == completed && event.text.isNotBlank()) {
                        val decision = speakerDecision()
                        if (decision == null || decision.allowed) {
                            onTranscript(event.text.trim())
                        } else {
                            update { it.copy(error = decision.status) }
                        }
                    }
                }
                is SttEvent.Error -> {
                    session += 1
                    update { it.copy(listening = false, partial = "", error = event.message) }
                }
            }
        }
    }

    private fun fail(message: String) = update { it.copy(error = message) }

    private fun update(change: (VoiceState) -> VoiceState) {
        val snapshot = synchronized(lock) { change(state).also { state = it } }
        onState(snapshot)
    }
}

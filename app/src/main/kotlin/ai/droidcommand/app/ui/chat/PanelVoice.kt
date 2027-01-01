package ai.droidcommand.app.ui.chat

import ai.droidcommand.app.voice.VoiceRuntime
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.voice.FileVoiceprintStore
import ai.droidcommand.voice.VoiceController
import ai.droidcommand.voice.VoiceIdManager
import ai.droidcommand.voice.VoiceState
import ai.droidcommand.voice.WakeWordController
import ai.droidcommand.voice.WakeWordState
import ai.droidcommand.voice.android.AndroidSpeechToText
import ai.droidcommand.voice.android.AndroidTextToSpeech
import ai.droidcommand.voice.android.SharedPreferencesVoiceSettingsStore
import ai.droidcommand.voice.neural.WakeWordHost
import ai.droidcommand.voice.selectTts
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Owns only the visible panel's audio. Neither a gesture nor an incoming intent starts recording. */
internal class PanelVoice(
    private val context: Context,
    runtime: VoiceRuntime,
    private val transcript: (String) -> Unit,
) {
    val state = MutableStateFlow(VoiceState())
    val wakeState = MutableStateFlow(WakeWordState())
    private val store = SharedPreferencesVoiceSettingsStore(context)
    private val speech = AndroidSpeechToText(context)
    private val systemVoice = AndroidTextToSpeech(context)
    private val gate = VoiceIdManager(
        FileVoiceprintStore(File(context.filesDir, "voice-id/voiceprint.txt")),
        { store.load().voiceId },
        JsonFileAuditLog(File(context.filesDir, "voice-id/audit.jsonl").toPath()),
    )
    private var wake: WakeWordController? = null
    private val voice = VoiceController(
        speech,
        selectTts(store.load().ttsEngine, runtime.neuralTts(), systemVoice),
        speakerGate = gate,
        utteranceAudio = speech,
    ) {
        state.value = it
        wake?.onVoiceState(it)
    }
    private val detector = runtime.wakeWordDetector()
    private var resumeChat: (() -> Unit)? = null

    fun permitted() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun holdChat() {
        if (resumeChat != null) return
        val release = WakeWordHost.release ?: return
        WakeWordHost.hold?.invoke() ?: return
        resumeChat = release
    }

    fun listen(useWakeWord: Boolean) {
        stop()
        holdChat()
        if (useWakeWord) {
            wake = WakeWordController(detector, voice, ::permitted, transcript) { wakeState.value = it }
            wake?.setEnabled(true)
        } else {
            voice.startListening(permitted(), transcript)
        }
    }

    fun speak(text: String) {
        stop()
        holdChat()
        voice.speak(text)
    }

    fun stop() {
        wake?.setEnabled(false)
        wake = null
        voice.cancelListening()
        voice.stopSpeaking()
        resumeChat?.invoke()
        resumeChat = null
    }

    fun close() {
        stop()
        systemVoice.shutdown()
    }
}

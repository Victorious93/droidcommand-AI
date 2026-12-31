package ai.droidcommand.app.ui.settings

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.voice.TtsEngineChoice
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Voice section of Settings. UNBUILT/UNTESTED. Options this build cannot honour are shown disabled with the
 * reason, not hidden and not pretended.
 */
@Composable
fun VoiceSettingsSection(viewModel: VoiceSettingsViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val s = ui.settings
    val context = LocalContext.current
    SectionLabel("Voice")
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Victor Assistant", style = MaterialTheme.typography.titleMedium)
            Note("Choose DroidCommand AI as your digital assistant if listed. The gesture opens Victor Assistant. Choose Open Chat to use the mic.")
            DroidSecondaryButton(
                onClick = {
                    val hint = "Open Android Settings and search for Digital assistant app."
                    try {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, hint, Toast.LENGTH_LONG).show()
                    } catch (_: SecurityException) {
                        Toast.makeText(context, hint, Toast.LENGTH_LONG).show()
                    }
                },
            ) { Text("Open default apps") }
        }
    }
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Spoken replies", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidSecondaryButton(onClick = { viewModel.setEngine(TtsEngineChoice.SYSTEM) }, enabled = s.ttsEngine != TtsEngineChoice.SYSTEM) { Text("System voice") }
                DroidSecondaryButton(onClick = { viewModel.setEngine(TtsEngineChoice.NEURAL) }, enabled = ui.features.neuralTts && s.ttsEngine != TtsEngineChoice.NEURAL) { Text("Neural voice") }
            }
            Note(if (ui.features.neuralTts) "Neural voice falls back to the system voice if its model is missing." else "Download the English voice under Voice models to use it.")
        }
    }
    ToggleCard(
        title = "Wake word",
        checked = s.wakeWord.enabled,
        enabled = ui.features.wakeWord,
        note = if (ui.features.wakeWord) "After the wake word, it listens, sends your request, and can speak the answer. Tools still ask first. Audio is not recorded or uploaded." else "Download the wake word model under Voice models to use it.",
        onChange = viewModel::setWakeWord,
    )
    ToggleCard(
        title = "Keep listening when the screen is off",
        checked = s.wakeWord.listenWhenScreenOff,
        enabled = ui.features.wakeWord && s.wakeWord.enabled,
        note = "Off by default: costs battery and keeps the microphone open while the phone is locked.",
        onChange = viewModel::setWakeWordScreenOff,
    )
    ToggleCard(
        title = "Voice approvals",
        checked = s.approval.enabled,
        enabled = true,
        note = "When an action asks for approval, the request is read aloud and you can say \"deny\" to refuse it. Approving always needs the on-screen button. Off by default.",
        onChange = viewModel::setApprovals,
    )
    ToggleCard(
        title = "Allow approving by voice",
        checked = s.approval.allowApproveByVoice,
        enabled = false,
        note = "Not available: every action that asks for approval in this app is treated as destructive, and destructive actions can only be approved on screen.",
        onChange = viewModel::setApproveByVoice,
    )
    ToggleCard(
        title = "Voice ID (speaker check)",
        checked = s.voiceId.enabled,
        enabled = true,
        note = "Optional and off by default. When on, a voice command is used only if the captured audio matches the voiceprint enrolled on this phone. Runs fully on this phone. It is a lightweight voice check, not a secure biometric: a recording of the enrolled voice could pass. " +
            (if (ui.voiceIdEnrolled) "A voiceprint is enrolled." else "No voiceprint is enrolled, so while Voice ID is on, voice commands are blocked.") +
            " Audio for the check comes from the speech recognizer, which may not share it; then voice commands are blocked while Voice ID is on.",
        onChange = viewModel::setVoiceId,
    )
    if (ui.voiceIdEnrolled) {
        DroidCard {
            DroidSecondaryButton(onClick = viewModel::clearVoiceId) { Text("Clear enrolled voiceprint") }
        }
    }
    SectionLabel("Voice models")
    if (ui.models.isEmpty()) {
        Note("No voice models are listed.")
    }
    ui.models.forEach { m ->
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(m.name, style = MaterialTheme.typography.titleMedium)
                Note("License: ${m.license}")
                m.message?.let { Note(it) }
                if (m.busy) Note("Downloading… " + megabytes(m.downloadedBytes ?: 0L))
                if (!m.busy && m.partialBytes > 0L && !m.installed) {
                    Note("Stopped at " + megabytes(m.partialBytes) + ". Resume continues from here; Cancel deletes what was downloaded.")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        // Start was pressed: Stop keeps what is downloaded, Cancel deletes it.
                        m.busy -> {
                            DroidSecondaryButton(onClick = { viewModel.stop(m.id) }, modifier = Modifier.testTag("voice_stop_${m.id}")) { Text("Stop") }
                            DroidSecondaryButton(onClick = { viewModel.cancel(m.id) }, modifier = Modifier.testTag("voice_cancel_${m.id}")) { Text("Cancel") }
                        }
                        m.installed -> DroidSecondaryButton(onClick = { viewModel.delete(m.id) }) { Text("Delete") }
                        else -> {
                            DroidPrimaryButton(onClick = { viewModel.install(m.id) }, modifier = Modifier.testTag("voice_start_${m.id}")) {
                                Text(if (m.partialBytes > 0L) "Resume" else "Download")
                            }
                            if (m.partialBytes > 0L) {
                                DroidSecondaryButton(onClick = { viewModel.cancel(m.id) }, modifier = Modifier.testTag("voice_cancel_${m.id}")) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleCard(title: String, checked: Boolean, enabled: Boolean, note: String, onChange: (Boolean) -> Unit) {
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
            }
            Note(note)
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun megabytes(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))

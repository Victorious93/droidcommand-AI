package ai.droidcommand.app.ui.settings

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.app.mode.ModeLabels
import ai.droidcommand.app.prefs.AdvancedPrefs
import ai.droidcommand.app.prefs.CodingTunnelChoice
import ai.droidcommand.app.ui.chat.ToolbarToggle
import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.DroidGroup
import ai.droidcommand.app.ui.components.DroidListRow
import ai.droidcommand.app.ui.components.PillTone
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.components.StatusPill
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.factory.WebSearchCatalog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Settings: look, where the AI runs, API keys, voice, pairing and links. Keys go straight to the Keystore-backed
 * vault; this screen never displays a stored key, only its [KeyStatus]. Written without an Android SDK and not yet
 * run on a device.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onOpenHelp: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenPcHosts: () -> Unit = {},
    onOpenAdvanced: () -> Unit = {},
    onReplaySetup: () -> Unit = {},
) {
    val status by viewModel.status.collectAsState()
    val searchStatus by viewModel.searchStatus.collectAsState()
    val hfStatus by viewModel.hfStatus.collectAsState()
    val ready = CloudProviderCatalog.all.count { (status[it] ?: KeyStatus.NOT_SET) == KeyStatus.SAVED }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("Settings", ScreenHelpCatalog.SETTINGS)
        ThemePickerSection()

        SectionLabel("Where the AI runs")
        DroidGroup {
            DroidListRow(
                title = "On-device models",
                subtitle = "Import a .gguf file or download one. Works offline.",
                icon = Icons.Filled.PhoneAndroid,
                onClick = onOpenModels,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            DroidListRow(
                title = "PC-hosted models",
                subtitle = "Ollama or an OpenAI-compatible server on your PC, over Wi-Fi or VPN.",
                icon = Icons.Filled.Computer,
                onClick = onOpenPcHosts,
            )
        }

        SectionLabel("Cloud providers · $ready of ${CloudProviderCatalog.all.size} ready")
        Text(
            "Stored encrypted on this device and never shown again after you save them. Chat uses the provider picked on the Chat screen; " +
                "without a key, an on-device model or a PC-hosted one, Chat cannot send.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DroidGroup {
            CloudProviderCatalog.all.forEachIndexed { index, provider ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                ApiKeyRow(
                    label = provider.label,
                    status = status[provider] ?: KeyStatus.NOT_SET,
                    onSave = { viewModel.save(provider, it) },
                    onClear = { viewModel.clear(provider) },
                )
            }
        }

        SubscriptionAgentsSection()

        SectionLabel("Web search (optional)")
        Text(
            "Used only while the Web search toggle in Chat is on. Each message is then sent to the search provider first.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DroidGroup {
            WebSearchCatalog.all.forEachIndexed { index, slot ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                ApiKeyRow(
                    label = slot.label,
                    status = searchStatus[slot] ?: KeyStatus.NOT_SET,
                    onSave = { viewModel.saveSearchKey(slot, it) },
                    onClear = { viewModel.clearSearchKey(slot) },
                )
            }
        }

        SectionLabel("Model downloads (optional)")
        DroidGroup {
            ApiKeyRow(
                label = "Hugging Face token",
                status = hfStatus,
                onSave = viewModel::saveHuggingFaceToken,
                onClear = viewModel::clearHuggingFaceToken,
                note = "Optional, for gated Hugging Face models. Stored encrypted on this phone, never in logs or settings backups. Used only for huggingface.co. Public GGUF search still works without it.",
            )
        }

        VoiceSettingsSection()
        FleetWorkerSection()
        IslandWipeSection()
        PasswordPairingSection()

        SectionLabel("More")
        DroidGroup {
            DroidListRow(
                title = "Setup guide",
                subtitle = "Replay the first-run walkthrough.",
                icon = Icons.Filled.PlayArrow,
                onClick = onReplaySetup,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            DroidListRow(
                title = "Help",
                subtitle = "What this app is, and what it will never do without asking.",
                icon = Icons.Filled.Info,
                onClick = onOpenHelp,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            DroidListRow(
                title = "Advanced",
                subtitle = "One-step commands, plans, memory, security tools and remote control.",
                icon = Icons.Filled.Tune,
                onClick = onOpenAdvanced,
            )
        }
    }
}

@Composable
internal fun ModeNamesSection(viewModel: SettingsViewModel) {
    val mode by viewModel.modeState.collectAsState()
    var pilotDraft by remember { mutableStateOf<String?>(null) }
    var forgeDraft by remember { mutableStateOf<String?>(null) }
    val pilotText = pilotDraft ?: mode.pilotLabel
    val forgeText = forgeDraft ?: mode.forgeLabel
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Mode 1 is the Pilot engine (one tool). Mode 2 is the Forge engine (an objective). A new name is only a label — it is saved on this device and does not change what either engine does. Leave a field blank to restore its default. At most ${ModeLabels.MAX_LENGTH} characters.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = pilotText,
                onValueChange = { pilotDraft = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Mode 1 label (Pilot)") },
            )
            OutlinedTextField(
                value = forgeText,
                onValueChange = { forgeDraft = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Mode 2 label (Forge)") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(onClick = {
                    viewModel.renameMode(AgentMode.PILOT, pilotText)
                    viewModel.renameMode(AgentMode.FORGE, forgeText)
                    pilotDraft = null
                    forgeDraft = null
                }) { Text("Save names") }
                DroidSecondaryButton(onClick = {
                    viewModel.resetModeLabels()
                    pilotDraft = null
                    forgeDraft = null
                }) { Text("Reset") }
            }
        }
    }
}

@Composable
internal fun AdvancedSection(viewModel: SettingsViewModel) {
    val toolbar by viewModel.toolbarToggles.collectAsState()
    val publicLimit by viewModel.publicClipLimit.collectAsState()
    val codingTunnel by viewModel.codingTunnel.collectAsState()
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Chat toolbar", style = MaterialTheme.typography.titleMedium)
            Text(
                "Hides a control from the chat toolbar. It does not change what the control does.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToolbarToggle.entries.forEach { toggle ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(toggle.label)
                    Switch(checked = toggle in toolbar, onCheckedChange = { viewModel.setToolbarToggle(toggle, it) })
                }
            }
            Text("Public clipboard history size", style = MaterialTheme.typography.titleMedium)
            AdvancedPrefs.PUBLIC_LIMIT_CHOICES.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = choice == publicLimit, onClick = { viewModel.setPublicClipLimit(choice) })
                    Text("$choice clips")
                }
            }
            Text("Coding tunnel", style = MaterialTheme.typography.titleMedium)
            Text(
                "On this device runs the plan, edit, and report stand-in. Paired is saved but not connected: no cloud host is built.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CodingTunnelChoice.entries.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = choice == codingTunnel, onClick = { viewModel.setCodingTunnel(choice) })
                    Text(if (choice == CodingTunnelChoice.LOCAL) "On this device" else "Paired (not connected)")
                }
            }
        }
    }
}

/**
 * One key as a collapsed line (name + status pill). Tapping opens the entry field, so ten key boxes are no longer
 * stacked on the screen at once. Collapses itself after a save.
 */
@Composable
private fun ApiKeyRow(label: String, status: KeyStatus, onSave: (String) -> Unit, onClear: () -> Unit, note: String? = null) {
    // Not rememberSaveable: a typed-but-unsaved key must not be written into the saved-instance Bundle.
    var input by remember { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf(false) }
    val (pillText, tone) = when (status) {
        KeyStatus.NOT_SET -> "Not set" to PillTone.Neutral
        KeyStatus.SAVED -> "Saved" to PillTone.Success
        KeyStatus.NEEDS_REENTRY -> "Re-enter" to PillTone.Warning
        KeyStatus.STORAGE_ERROR -> "Error" to PillTone.Error
    }
    Column {
        DroidListRow(
            title = label,
            onClick = { open = !open },
            icon = Icons.Filled.Key,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(pillText, tone)
                    Icon(
                        if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (open) "Collapse $label" else "Edit $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
        if (open) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(statusText(status), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (status == KeyStatus.SAVED) "Replace key" else "API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DroidPrimaryButton(onClick = {
                        onSave(input)
                        input = ""
                        open = false
                    }, enabled = input.isNotBlank()) { Text("Save") }
                    DroidSecondaryButton(onClick = onClear, enabled = status != KeyStatus.NOT_SET) { Text("Remove") }
                }
            }
        }
    }
}

private fun statusText(status: KeyStatus) = when (status) {
    KeyStatus.NOT_SET -> "Not set"
    KeyStatus.SAVED -> "Saved"
    KeyStatus.NEEDS_REENTRY -> "Stored key can no longer be decrypted — enter it again"
    KeyStatus.STORAGE_ERROR -> "Storage error — try again"
}

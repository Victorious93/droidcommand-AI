package ai.droidcommand.app.ui.pchost

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.DroidSwitchRow
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.settings.KeyStatus
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.llm.pchost.AuthorizedPcSession
import ai.droidcommand.llm.pchost.PcCheckFact
import ai.droidcommand.llm.pchost.PcCheckState
import ai.droidcommand.llm.pchost.PcHostCheckReport
import ai.droidcommand.llm.pchost.PcHostCopy
import ai.droidcommand.llm.pchost.PcHostKind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Settings, PC-hosted models: one card per server kind with its address, optional key, a connection test, the
 * models the server lists (each marked "on your PC" or "cloud-backed") and the switch that makes AI Chat use it.
 * Compiles; never run on a device.
 */
@Composable
fun PcHostScreen(viewModel: PcHostViewModel = hiltViewModel(), onOpenModels: () -> Unit = {}) {
    val cards by viewModel.cards.collectAsState()
    val talk by viewModel.talkToPc.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshTalkToPc() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("PC-hosted models", ScreenHelpCatalog.PC_HOSTS)
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(PcHostCopy.TWO_WORKFLOWS, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(PcHostCopy.TOOLS, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(PcHostCopy.CHAT_ONLY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DroidSecondaryButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) { Text("Import a model file onto this phone instead") }
            }
        }
        if (talk.enabled) {
            DroidCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(PcHostCopy.CHECK_INTRO, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(PcHostCopy.PIN_INTRO, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        cards.forEach { card ->
            SectionLabel(card.kind.label)
            ServerCard(card, viewModel, showCheck = talk.enabled)
        }
        if (talk.enabled) {
            SessionsSection(talk, viewModel)
        }
    }
}

@Composable
private fun ServerCard(card: PcHostCard, viewModel: PcHostViewModel, showCheck: Boolean) {
    val kind = card.kind
    // Starts from the saved address once it has loaded; after that it is whatever the owner is typing.
    var draft by remember(card.address) { mutableStateOf(card.address.orEmpty()) }
    var typedModel by remember(card.address) { mutableStateOf("") }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (kind) {
                    PcHostKind.OLLAMA -> "The address of the PC running Ollama, on your Wi-Fi or VPN. Port 11434 is added if you leave it out."
                    PcHostKind.OPENAI_COMPATIBLE -> "The address and port of an OpenAI-compatible server on your PC (llama.cpp's llama-server, LM Studio, vLLM). A trailing /v1 is fine."
                },
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("PC address, e.g. ${kind.example}") },
                isError = card.addressError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            card.addressError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            card.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (card.testing) {
                    DroidSecondaryButton(onClick = { viewModel.cancelTest(kind) }) { Text("Cancel test") }
                } else {
                    DroidPrimaryButton(onClick = { viewModel.saveAndTest(kind, draft) }, enabled = draft.isNotBlank()) { Text("Save and test connection") }
                }
                DroidTextButton(onClick = { viewModel.forget(kind) }, enabled = card.address != null) { Text("Forget") }
            }
            card.testMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (card.testOk == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (showCheck) {
                PinRow(card, viewModel)
                CheckFacts(card.check)
            }

            if (card.address != null) {
                Text(
                    if (card.model.isBlank()) "No model chosen yet." else "Model: ${card.model} — ${card.modelLocation.orEmpty()}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                card.models.forEach { model ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = model.id == card.model, onClick = { viewModel.pickModel(kind, model) })
                        Column {
                            Text(model.id, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                listOfNotNull(model.locationLabel(), model.detail).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = typedModel,
                    onValueChange = { typedModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Or type a model name") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
                DroidSecondaryButton(
                    onClick = {
                        viewModel.typeModel(kind, typedModel)
                        typedModel = ""
                    },
                    enabled = typedModel.isNotBlank(),
                ) { Text("Use this name") }

                card.toolStatus?.let { status ->
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    card.toolDetail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
                    DroidSecondaryButton(onClick = { viewModel.checkTools(kind) }, enabled = !card.checkingTools) {
                        Text(if (card.checkingTools) "Asking the server…" else "Check tool support")
                    }
                    DroidSwitchRow(
                        title = "Offer tools anyway",
                        subtitle = "For a server that cannot report tool support. If the model cannot use them, the reply says so.",
                        checked = card.toolsForced,
                        onCheckedChange = { viewModel.setToolsForced(kind, it) },
                    )
                }

                if (card.usedByChat) {
                    Text("AI Chat sends its messages to this server.", style = MaterialTheme.typography.bodyMedium)
                    DroidSecondaryButton(onClick = { viewModel.stopUsingInChat(kind) }, modifier = Modifier.fillMaxWidth()) { Text("Stop using in AI Chat") }
                } else {
                    DroidPrimaryButton(onClick = { viewModel.useInChat(kind) }, enabled = card.model.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text("Use in AI Chat")
                    }
                }
            }

            KeyRow(card.keyStatus, onSave = { viewModel.saveKey(kind, it) }, onClear = { viewModel.clearKey(kind) })
        }
    }
}

@Composable
private fun PinRow(card: PcHostCard, viewModel: PcHostViewModel) {
    var draft by remember(card.pin) { mutableStateOf(card.pin) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        if (card.pin.isBlank()) "No public-key pin saved." else "A public-key pin is saved.",
        style = MaterialTheme.typography.bodySmall,
        color = muted,
    )
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        modifier = Modifier.fillMaxWidth().testTag("pc_talk_pin"),
        singleLine = true,
        label = { Text("Approved PC public-key pin") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    card.pinError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DroidSecondaryButton(onClick = { viewModel.savePin(card.kind, draft) }, enabled = draft.isNotBlank()) {
            Text("Save pin")
        }
        DroidTextButton(onClick = { viewModel.clearPin(card.kind) }, enabled = card.pin.isNotBlank()) {
            Text("Remove pin")
        }
    }
}

@Composable
private fun CheckFacts(report: PcHostCheckReport) {
    Column(
        modifier = Modifier.testTag("pc_talk_check"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FactLine("pc_talk_check_reachability", report.reachability)
        FactLine("pc_talk_check_certificate", report.certificate)
        FactLine("pc_talk_check_authorization", report.authorization)
        FactLine("pc_talk_check_model", report.model)
        FactLine("pc_talk_check_execution", report.execution)
    }
}

@Composable
private fun FactLine(tag: String, fact: PcCheckFact) {
    Text(
        fact.message,
        modifier = Modifier.testTag(tag),
        style = MaterialTheme.typography.bodyMedium,
        color = factColor(fact.state),
    )
}

@Composable
private fun factColor(state: PcCheckState): Color {
    val scheme = MaterialTheme.colorScheme
    return when (state) {
        PcCheckState.FAILED -> scheme.error
        PcCheckState.OK -> scheme.onSurface
        PcCheckState.UNKNOWN -> scheme.onSurfaceVariant
    }
}

@Composable
private fun SessionsSection(talk: TalkToPcUi, viewModel: PcHostViewModel) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SectionLabel("Last PC checks")
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PcHostCopy.SESSIONS_INTRO, style = MaterialTheme.typography.bodySmall, color = muted)
            if (talk.sessions.isEmpty()) {
                Text(PcHostCopy.SESSIONS_EMPTY, style = MaterialTheme.typography.bodySmall, color = muted)
            } else {
                talk.sessions.forEach { session ->
                    SessionCard(
                        session = session,
                        selected = talk.inspected?.id == session.id,
                        onLook = { viewModel.inspectSession(session.id) },
                    )
                }
            }
            talk.inspected?.let { inspected ->
                Text("Looking at a saved snapshot. Nothing was sent.", style = MaterialTheme.typography.bodySmall, color = muted)
                SessionCard(session = inspected, selected = true, onLook = null)
                DroidSecondaryButton(onClick = { viewModel.closeInspection() }) { Text("Close") }
            }
        }
    }
}

@Composable
private fun SessionCard(session: AuthorizedPcSession, selected: Boolean, onLook: (() -> Unit)?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DroidCard(
        modifier = Modifier.testTag("pc_talk_session_${session.id}"),
        borderColor = if (selected || session.stale) {
            if (session.stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline
        },
        onClick = onLook,
    ) {
        Text(PcHostCopy.sessionHost(session), style = MaterialTheme.typography.bodyMedium)
        Text(PcHostCopy.sessionModel(session), style = MaterialTheme.typography.bodySmall, color = muted)
        Text(
            PcHostCopy.sessionStatus(session),
            style = MaterialTheme.typography.bodyMedium,
            color = if (session.stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(PcHostCopy.sessionLastUpdate(session.lastUpdateMillis), style = MaterialTheme.typography.bodySmall, color = muted)
        if (onLook != null) {
            Text("Look", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun KeyRow(status: KeyStatus, onSave: (String) -> Unit, onClear: () -> Unit) {
    // Not rememberSaveable: a typed-but-unsaved key must not be written into the saved-instance Bundle.
    var input by remember { mutableStateOf("") }
    Text(
        "API key (optional): only if you set one on the server. Stored encrypted on this phone, sent only to this server, never shown again. " +
            when (status) {
                KeyStatus.NOT_SET -> "None saved."
                KeyStatus.SAVED -> "A key is saved."
                KeyStatus.NEEDS_REENTRY -> "The stored key can no longer be decrypted — enter it again."
                KeyStatus.STORAGE_ERROR -> "Storage error — try again."
            },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("API key (optional)") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DroidSecondaryButton(onClick = {
            onSave(input)
            input = ""
        }, enabled = input.isNotBlank()) { Text("Save key") }
        DroidTextButton(onClick = onClear, enabled = status != KeyStatus.NOT_SET) { Text("Remove key") }
    }
}

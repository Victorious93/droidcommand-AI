package ai.droidcommand.app.customassistants

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.AccentBlueBright
import ai.droidcommand.app.ui.theme.AccentCyan
import ai.droidcommand.app.ui.theme.AccentGreenBright
import ai.droidcommand.app.ui.theme.AccentIndigo
import ai.droidcommand.app.ui.theme.AccentOrangeBright
import ai.droidcommand.app.ui.theme.AccentPurpleBright
import ai.droidcommand.app.ui.theme.AccentTealBright
import ai.droidcommand.app.ui.theme.DroidDangerButton
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.assistants.AssistantAccent
import ai.droidcommand.assistants.AssistantGlyph
import ai.droidcommand.assistants.AssistantLimits
import ai.droidcommand.assistants.AssistantModelChoice
import ai.droidcommand.assistants.CustomAssistant
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantsScreen(viewModel: AssistantsViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var instructions by rememberSaveable { mutableStateOf("") }
    var glyph by rememberSaveable { mutableStateOf(AssistantGlyph.CHAT.name) }
    var accent by rememberSaveable { mutableStateOf(AssistantAccent.BLUE.name) }
    var modelIndex by rememberSaveable { mutableStateOf(0) }
    var temperature by rememberSaveable { mutableStateOf("") }
    var maxTokens by rememberSaveable { mutableStateOf("") }
    var selectedTools by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selectedSkills by rememberSaveable { mutableStateOf(listOf<String>()) }
    var enabled by rememberSaveable { mutableStateOf(true) }
    val scroll = rememberScrollState()
    val context = LocalContext.current
    val close = {
        editorOpen = false
        editingId = null
        name = ""
        instructions = ""
        glyph = AssistantGlyph.CHAT.name
        accent = AssistantAccent.BLUE.name
        modelIndex = 0
        temperature = ""
        maxTokens = ""
        selectedTools = emptyList()
        selectedSkills = emptyList()
        enabled = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp)
            .testTag("custom_assistants_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("Custom assistants", ScreenHelpCatalog.CUSTOM_ASSISTANTS)
        Text(
            "Make a few named assistants for Chat. Each one has instructions, a model, and an optional shorter list of skills and tools. " +
                "Tools can only be taken from what this app already allows. Approvals, rate limits and safety checks stay the same.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ui.enabled) {
            DroidCard(modifier = Modifier.testTag("custom_assistants_off")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Custom assistants are off", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Off until you switch them on. Restoring a settings backup turns this off again. " +
                            "Chat keeps working exactly as it does today.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DroidPrimaryButton(onClick = viewModel::turnOn, modifier = Modifier.fillMaxWidth().testTag("custom_assistants_turn_on")) {
                        Text("Turn on custom assistants")
                    }
                }
            }
        }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        ui.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        if (ui.enabled) {
            DroidSecondaryButton(
                onClick = {
                    editingId = null
                    name = ""
                    instructions = ""
                    selectedTools = emptyList()
                    selectedSkills = emptyList()
                    enabled = true
                    editorOpen = true
                },
                modifier = Modifier.fillMaxWidth().testTag("custom_assistants_new"),
            ) { Text("New assistant") }

            if (editorOpen) {
                Editor(
                    title = if (editingId == null) "New assistant" else "Edit assistant",
                    name = name,
                    onName = { name = it },
                    instructions = instructions,
                    onInstructions = { instructions = it },
                    glyph = AssistantGlyph.fromWire(glyph),
                    onGlyph = { glyph = it.name },
                    accent = AssistantAccent.fromWire(accent),
                    onAccent = { accent = it.name },
                    models = ui.models,
                    modelIndex = modelIndex.coerceIn(0, (ui.models.size - 1).coerceAtLeast(0)),
                    onModelIndex = { modelIndex = it },
                    temperature = temperature,
                    onTemperature = { temperature = it },
                    maxTokens = maxTokens,
                    onMaxTokens = { maxTokens = it },
                    tools = ui.tools.map { it.name to it.description },
                    selectedTools = selectedTools,
                    onTools = { selectedTools = it },
                    skills = ui.skills,
                    selectedSkills = selectedSkills,
                    onSkills = { selectedSkills = it },
                    enabled = enabled,
                    onEnabled = { enabled = it },
                    onSave = {
                        val temp = temperature.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                        val length = maxTokens.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                        val choice = ui.models.getOrNull(modelIndex)?.choice ?: AssistantModelChoice.CURRENT
                        if (viewModel.save(
                                id = editingId,
                                name = name,
                                instructions = instructions,
                                glyph = AssistantGlyph.fromWire(glyph),
                                accent = AssistantAccent.fromWire(accent),
                                model = choice,
                                temperature = temp,
                                maxOutputTokens = length,
                                allowedTools = selectedTools.toSet(),
                                allowedSkills = selectedSkills.toSet(),
                                enabled = enabled,
                            )
                        ) {
                            close()
                        }
                    },
                    onCancel = close,
                )
            }

            SectionLabel("Your assistants")
            ui.assistants.forEach { assistant ->
                AssistantCard(
                    assistant = assistant,
                    active = assistant.id == ui.activeId,
                    onUse = { viewModel.setActive(assistant.id) },
                    onEdit = if (assistant.builtIn) {
                        null
                    } else {
                        {
                            editingId = assistant.id
                            name = assistant.name
                            instructions = assistant.instructions
                            glyph = assistant.glyph.name
                            accent = assistant.accent.name
                            modelIndex = ui.models.indexOfFirst { it.choice == assistant.model }.takeIf { it >= 0 } ?: 0
                            temperature = assistant.temperature?.toString().orEmpty()
                            maxTokens = assistant.maxOutputTokens?.toString().orEmpty()
                            selectedTools = assistant.allowedTools?.sorted().orEmpty()
                            selectedSkills = assistant.allowedSkills?.sorted().orEmpty()
                            enabled = assistant.enabled
                            editorOpen = true
                        }
                    },
                    onDelete = if (assistant.builtIn) null else ({ viewModel.askDelete(assistant) }),
                    onExportJson = {
                        copy(context, viewModel.exportJson(assistant))
                    },
                    onExportPlain = {
                        copy(context, viewModel.exportPlain(assistant))
                    },
                    onToggle = if (assistant.builtIn) null else ({ viewModel.setEnabled(assistant.id, it) }),
                )
            }

            SectionLabel("Import")
            DroidCard(modifier = Modifier.testTag("custom_assistants_import")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste JSON or plain text. No scripts, keys, or download links. Imported assistants start off and have no tool permissions until you tick them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        ui.importDraft,
                        viewModel::setImportDraft,
                        label = { Text("Paste here") },
                        modifier = Modifier.fillMaxWidth().testTag("custom_assistants_import_text"),
                        minLines = 4,
                    )
                    DroidSecondaryButton(onClick = viewModel::previewImport, modifier = Modifier.testTag("custom_assistants_import_preview")) {
                        Text("Show what it contains")
                    }
                }
            }
        }
    }

    ui.pendingDelete?.let { assistant ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete \"${assistant.name}\"?") },
            text = { Text("This assistant is removed from this phone. Chat will use the default assistant if this one was selected. This cannot be undone.") },
            confirmButton = { DroidDangerButton(onClick = viewModel::confirmDelete, modifier = Modifier.testTag("custom_assistants_delete_confirm")) { Text("Delete") } },
            dismissButton = { DroidTextButton(onClick = viewModel::cancelDelete) { Text("Cancel") } },
        )
    }
    ui.importPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::dismissImport,
            title = { Text("Imported assistant") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("Name: ${preview.name}")
                    Text("Model: ${preview.model.describe()}")
                    preview.temperature?.let { Text("Temperature: $it") }
                    preview.maxOutputTokens?.let { Text("Length: $it tokens") }
                    Text("Tools listed (not granted): ${preview.declaredTools.joinToString(", ").ifBlank { "none" }}")
                    Text("Skills listed (not granted): ${preview.declaredSkills.joinToString(", ").ifBlank { "none" }}")
                    Text("Instructions:\n${preview.instructions.ifBlank { "(none)" }}")
                    preview.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { DroidPrimaryButton(onClick = viewModel::commitImport, modifier = Modifier.testTag("custom_assistants_import_add")) { Text("Add (starts off)") } },
            dismissButton = { DroidTextButton(onClick = viewModel::dismissImport) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantCard(
    assistant: CustomAssistant,
    active: Boolean,
    onUse: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onExportJson: () -> Unit,
    onExportPlain: () -> Unit,
    onToggle: ((Boolean) -> Unit)?,
) {
    DroidCard(modifier = Modifier.testTag("custom_assistant_${assistant.id}")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(assistant.accent.composeColor()))
                Text(assistant.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (active) {
                    Text("In Chat", style = MaterialTheme.typography.labelMedium, color = AccentCyan)
                }
            }
            Text(
                if (assistant.builtIn) {
                    "Built-in. Same as Chat today: the model you already picked, no extra instructions, no extra tool list."
                } else {
                    assistant.instructions.ifBlank { "(no extra instructions)" }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Model: ${assistant.model.describe()}", style = MaterialTheme.typography.bodySmall)
            if (!assistant.builtIn && assistant.declaredTools.isNotEmpty()) {
                Text("Listed tools: ${assistant.declaredTools.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
            }
            if (!assistant.enabled && !assistant.builtIn) {
                Text("Off. Read it, tick tools you want, then turn it on.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DroidPrimaryButton(onClick = onUse) { Text("Use in Chat") }
                onEdit?.let { DroidSecondaryButton(onClick = it) { Text("Edit") } }
                DroidTextButton(onClick = onExportJson) { Text("Copy JSON") }
                DroidTextButton(onClick = onExportPlain) { Text("Copy text") }
                onDelete?.let { DroidTextButton(onClick = it) { Text("Delete") } }
            }
            onToggle?.let { toggle ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("On", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = assistant.enabled, onCheckedChange = toggle)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Editor(
    title: String,
    name: String,
    onName: (String) -> Unit,
    instructions: String,
    onInstructions: (String) -> Unit,
    glyph: AssistantGlyph,
    onGlyph: (AssistantGlyph) -> Unit,
    accent: AssistantAccent,
    onAccent: (AssistantAccent) -> Unit,
    models: List<AssistantModelOption>,
    modelIndex: Int,
    onModelIndex: (Int) -> Unit,
    temperature: String,
    onTemperature: (String) -> Unit,
    maxTokens: String,
    onMaxTokens: (String) -> Unit,
    tools: List<Pair<String, String>>,
    selectedTools: List<String>,
    onTools: (List<String>) -> Unit,
    skills: List<String>,
    selectedSkills: List<String>,
    onSkills: (List<String>) -> Unit,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    var modelMenu by rememberSaveable { mutableStateOf(false) }
    DroidCard(modifier = Modifier.testTag("custom_assistants_editor")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, onName, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                instructions,
                onInstructions,
                label = { Text("Personality / instructions") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 4,
                supportingText = { Text("Up to ${AssistantLimits.MAX_INSTRUCTIONS} characters. This does not grant tools.") },
            )
            Text("Icon", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistantGlyph.entries.forEach { item ->
                    FilterChip(selected = item == glyph, onClick = { onGlyph(item) }, label = { Text(item.label) })
                }
            }
            Text("Colour", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistantAccent.entries.forEach { item ->
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(item.composeColor())
                            .then(if (item == accent) Modifier.border(2.dp, Color.White, CircleShape) else Modifier)
                            .clickable { onAccent(item) }
                            .testTag("custom_assistants_color_${item.name}"),
                    )
                }
            }
            Text("Model", style = MaterialTheme.typography.labelMedium)
            Box {
                DroidSecondaryButton(onClick = { modelMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(models.getOrNull(modelIndex)?.label ?: "Use the model already selected in Chat")
                }
                DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                    models.forEachIndexed { index, option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                onModelIndex(index)
                                modelMenu = false
                            },
                        )
                    }
                }
            }
            OutlinedTextField(
                temperature,
                onTemperature,
                label = { Text("Temperature (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                maxTokens,
                onMaxTokens,
                label = { Text("Max reply length in tokens (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Tools this assistant may offer (tick to allow; they still need your approval)", style = MaterialTheme.typography.labelMedium)
            tools.forEach { (toolName, description) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = toolName in selectedTools,
                        onCheckedChange = { on ->
                            onTools(if (on) (selectedTools + toolName).distinct() else selectedTools - toolName)
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(toolName, style = MaterialTheme.typography.bodyMedium)
                        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (skills.isNotEmpty()) {
                Text("Skill files this assistant may use", style = MaterialTheme.typography.labelMedium)
                skills.forEach { skill ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = skill in selectedSkills,
                            onCheckedChange = { on ->
                                onSkills(if (on) (selectedSkills + skill).distinct() else selectedSkills - skill)
                            },
                        )
                        Text(skill)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Assistant is on", modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = onEnabled)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(onClick = onSave, modifier = Modifier.testTag("custom_assistants_save")) { Text("Save") }
                DroidTextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("assistant", text))
}

private fun AssistantAccent.composeColor(): Color = when (this) {
    AssistantAccent.CYAN -> AccentCyan
    AssistantAccent.MAGENTA -> Color(0xFFFF2BD6)
    AssistantAccent.BLUE -> AccentBlueBright
    AssistantAccent.INDIGO -> AccentIndigo
    AssistantAccent.TEAL -> AccentTealBright
    AssistantAccent.PURPLE -> AccentPurpleBright
    AssistantAccent.ORANGE -> AccentOrangeBright
    AssistantAccent.GREEN -> AccentGreenBright
}

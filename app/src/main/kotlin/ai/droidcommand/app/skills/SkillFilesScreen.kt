package ai.droidcommand.app.skills

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitle
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Skill files are instruction folders (SKILL.md) the AI can turn on.
 * These are not the older "Chat prompts" saved in the Chat library.
 */
@Composable
fun SkillFilesScreen(viewModel: SkillFilesViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val drafts = remember { mutableStateMapOf<String, String>() }
    var confirmReplace by rememberSaveable { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFromUri(uri)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) viewModel.writeExport(uri)
    }
    LaunchedEffect(ui.exportRequest) {
        val request = ui.exportRequest ?: return@LaunchedEffect
        exporter.launch(request.suggestedName)
        viewModel.consumeExportRequest()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("skill_files_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Skill files")
        Text(
            "These are instruction files the AI can follow. They are different from Chat prompts " +
                "(the short system text you save inside Chat). Turning a skill on adds its instructions " +
                "to later AI work. Tools a skill mentions still need your approval.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ui.error != null) {
            Text(ui.error!!, color = MaterialTheme.colorScheme.error)
        }
        if (ui.status != null) {
            Text(ui.status!!, color = MaterialTheme.colorScheme.primary)
        }

        val preview = ui.preview
        if (preview != null) {
            SkillImportPreviewCard(
                preview = preview,
                busy = ui.busy,
                onAdd = {
                    when {
                        preview.nameConflict -> confirmReplace = true
                        else -> viewModel.addSkill()
                    }
                },
                onCancel = viewModel::cancelPreview,
            )
        } else {
            DroidSecondaryButton(onClick = viewModel::refresh, enabled = !ui.busy) { Text("Refresh list") }
            if (ui.importVisible) {
                DroidPrimaryButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !ui.busy,
                    modifier = Modifier.testTag("skill_files_import"),
                ) { Text("Import skill file") }
                Text(
                    "Pick a SKILL.md file, or a zip of one plus plain-text notes, from this phone. " +
                        "Nothing is added until you review it and tap Add skill. Scripts are never run.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ui.skills.isEmpty()) {
                Text(
                    "No skill files found yet. Put a SKILL.md folder under the skills directory on this phone, then refresh.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            ui.skills.forEach { row ->
                DroidCard(modifier = Modifier.testTag("skill_file_${row.name}")) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(row.name, style = MaterialTheme.typography.titleMedium)
                                Text(row.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = row.enabled,
                                onCheckedChange = { on -> viewModel.setEnabled(row.name, on) },
                                modifier = Modifier.testTag("skill_file_toggle_${row.name}"),
                            )
                        }
                        if (row.parameters.isNotEmpty()) {
                            SectionLabel("Settings to fill in")
                            row.parameters.forEach { param ->
                                val key = "${row.name}.${param.name}"
                                val value = drafts[key] ?: row.values[param.name].orEmpty()
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = { drafts[key] = it },
                                    label = {
                                        Text(
                                            buildString {
                                                append(param.name)
                                                if (param.required) append(" (required)")
                                                if (param.description.isNotBlank()) append(" — ").append(param.description)
                                            },
                                        )
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("skill_param_${row.name}_${param.name}"),
                                )
                            }
                            DroidPrimaryButton(
                                onClick = {
                                    val values = row.parameters.associate { param ->
                                        val key = "${row.name}.${param.name}"
                                        param.name to (drafts[key] ?: row.values[param.name].orEmpty())
                                    }
                                    viewModel.saveParameters(row.name, values)
                                },
                            ) { Text("Save settings") }
                        }
                        if (row.declaredTools.isNotEmpty()) {
                            Text(
                                "Mentions tools: " + row.declaredTools.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (row.missingRequired.isNotEmpty()) {
                            Text(
                                "Still empty: " + row.missingRequired.joinToString(", "),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DroidTextButton(onClick = { viewModel.requestExport(row.name) }) { Text("Export") }
                            DroidTextButton(
                                onClick = { viewModel.requestDelete(row.name) },
                                modifier = Modifier.testTag("skill_file_delete_${row.name}"),
                            ) { Text("Delete") }
                        }
                    }
                }
            }
            DroidTextButton(onClick = viewModel::openSkillsFolder) { Text("Open skills folder path") }
            if (ui.folderHint != null) {
                Text(ui.folderHint!!, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }

    if (confirmReplace && ui.preview != null) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("A skill named ${ui.preview!!.name} already exists") },
            text = {
                Text("Replace the existing skill, or save this one under a new name? Replacing turns the skill off. This does not skip tool approval.")
            },
            confirmButton = {
                DroidTextButton(
                    onClick = {
                        confirmReplace = false
                        viewModel.addSkillReplacing()
                    },
                ) { Text("Replace") }
            },
            dismissButton = {
                Row {
                    DroidTextButton(
                        onClick = {
                            confirmReplace = false
                            showRename = true
                        },
                    ) { Text("Rename") }
                    DroidTextButton(onClick = { confirmReplace = false }) { Text("Cancel") }
                }
            },
        )
    }
    if (showRename && ui.preview != null) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Save under a new name") },
            text = {
                OutlinedTextField(
                    value = ui.renameDraft,
                    onValueChange = viewModel::setRenameDraft,
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("skill_import_rename"),
                )
            },
            confirmButton = {
                DroidTextButton(
                    onClick = {
                        showRename = false
                        viewModel.addSkillRenamed()
                    },
                ) { Text("Add skill") }
            },
            dismissButton = { DroidTextButton(onClick = { showRename = false }) { Text("Cancel") } },
        )
    }
    ui.pendingDelete?.let { name ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete $name?") },
            text = { Text("This removes the skill files from this phone. It cannot be undone.") },
            confirmButton = {
                DroidTextButton(onClick = viewModel::confirmDelete, modifier = Modifier.testTag("skill_file_delete_confirm")) {
                    Text("Delete")
                }
            },
            dismissButton = { DroidTextButton(onClick = viewModel::cancelDelete) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SkillImportPreviewCard(
    preview: SkillImportPreviewUi,
    busy: Boolean,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
) {
    DroidCard(modifier = Modifier.testTag("skill_import_preview")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preview", style = MaterialTheme.typography.titleMedium)
            Text("From: ${preview.sourceLabel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(preview.name, style = MaterialTheme.typography.titleSmall)
            Text(preview.description, style = MaterialTheme.typography.bodyMedium)
            if (preview.nameConflict) {
                Text(
                    "A skill with this name is already installed. Add skill will ask you to replace or rename it.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            SectionLabel("Full text")
            Text(preview.body, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            SectionLabel("Included files")
            preview.files.forEach { file ->
                Text(
                    buildString {
                        append(file.path)
                        if (file.flagged) {
                            append(" — flagged")
                            if (!file.flagReason.isNullOrBlank()) append(" (").append(file.flagReason).append(")")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (file.flagged) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (preview.warnings.isNotEmpty()) {
                SectionLabel("Warnings")
                preview.warnings.forEach { warning ->
                    Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            DroidPrimaryButton(
                onClick = onAdd,
                enabled = !busy,
                modifier = Modifier.testTag("skill_import_add"),
            ) { Text("Add skill") }
            DroidTextButton(onClick = onCancel, enabled = !busy) { Text("Cancel") }
        }
    }
}

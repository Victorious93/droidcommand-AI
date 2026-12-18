package ai.droidcommand.app.ui.automation

import ai.droidcommand.app.automation.AutomationAction
import ai.droidcommand.app.automation.AutomationKey
import ai.droidcommand.app.automation.VictorTaskerCondition
import ai.droidcommand.app.automation.VictorTaskerRoute
import ai.droidcommand.app.automation.VictorTaskerStepOptions
import ai.droidcommand.app.automation.VictorTaskerWorkflowEditing
import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitle
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.llm.factory.CloudProviderCatalog
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Automation keys: saved shell commands and AI slash commands. Every run waits for the owner's approval, and a shell
 * key runs only an executable on the allowlist.
 */
@Composable
fun AutomationScreen(viewModel: AutomationViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeleteWorkflowId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeleteKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmVictorLinux by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refreshTaskerRequest() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("VictorTasker · Automation Center")
        Text(
            "Build multi-step workflows from approved automation keys. Each execution still requires approval. " +
                "You can also schedule reminders to review workflows without allowing unattended shell execution.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        SectionLabel("External Tasker")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Allow Tasker review requests", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.taskerRequestsEnabled,
                        onCheckedChange = viewModel::setTaskerRequestsEnabled,
                    )
                }
                Text(
                    "Tasker actions can ask DroidCommand to review a saved workflow. " +
                        "They cannot run shell commands automatically; you must approve each step. " +
                        "Android notification access is needed to display background requests.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.pendingTaskerWorkflowId?.let { id ->
                    val workflow = state.workflows.firstOrNull { it.id == id }
                    Text(
                        "Tasker requested: " + (workflow?.label ?: "Unknown workflow"),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(
                            onClick = viewModel::runPendingTaskerWorkflow,
                            enabled = !state.running && workflow != null,
                        ) { Text("Review and run") }
                        DroidSecondaryButton(onClick = viewModel::dismissTaskerRequest) { Text("Dismiss") }
                    }
                }
                DroidSecondaryButton(onClick = viewModel::refreshTaskerRequest) {
                    Text("Check pending requests")
                }
            }
        }

        SectionLabel("VictorLinux requests")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Allow VictorLinux to request workflows", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = state.victorLinuxRequestsEnabled,
                        onCheckedChange = { on -> if (on) confirmVictorLinux = true else viewModel.setVictorLinuxRequestsEnabled(false) },
                    )
                }
                Text(
                    "Off by default. Only your paired, certificate-checked VictorLinux coordinator can ask, and only for workflows " +
                        "you offer below. You approve every run on this phone, and every step asks again. VictorLinux schedules " +
                        "fleet jobs; this phone's reminders stay local.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val offered = state.workflows.filter { it.id in state.offeredToVictorLinux }
                if (state.victorLinuxRequestsEnabled && offered.isEmpty()) {
                    Text("No workflows offered yet. Use \"Offer to VictorLinux\" under a workflow.", style = MaterialTheme.typography.bodySmall)
                }
                offered.forEach { workflow ->
                    SelectionContainer {
                        Text(
                            workflow.label + " — id " + workflow.id,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
        }

        SectionLabel("Scheduled reviews")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Optional hourly or daily reminders use Android WorkManager. Timing is approximate: Doze and battery saver " +
                        "can delay them. Reminders never run commands in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.pendingScheduledReviews.isEmpty()) {
                    Text("No scheduled workflows awaiting review.", style = MaterialTheme.typography.bodySmall)
                }
                state.pendingScheduledReviews.forEach { id ->
                    val workflow = state.workflows.firstOrNull { it.id == id }
                    Text(
                        "Review requested: " + (workflow?.label ?: "Deleted workflow"),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(
                            onClick = { viewModel.runScheduledReview(id) },
                            enabled = !state.running && workflow != null,
                        ) { Text("Review and run") }
                        DroidSecondaryButton(onClick = { viewModel.dismissScheduledReview(id) }) {
                            Text("Dismiss")
                        }
                    }
                }
                DroidSecondaryButton(onClick = viewModel::refreshTaskerRequest) { Text("Refresh review requests") }
            }
        }

        SectionLabel("Workflows")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.workflows.isEmpty()) {
                    Text("No workflows yet. Create one below.", style = MaterialTheme.typography.bodySmall)
                }
                state.workflows.forEach { workflow ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (editingId == workflow.id) {
                            WorkflowEditor(
                                title = "Edit workflow",
                                keys = state.keys,
                                initialLabel = workflow.label,
                                initialSteps = workflow.stepIds,
                                initialOptions = workflow.alignedOptions(),
                                initialTotalSeconds = workflow.totalTimeoutSeconds,
                                saveText = "Save changes",
                                onSave = { label, steps, options, total ->
                                    viewModel.updateWorkflow(workflow.id, label, steps, options, total)
                                    editingId = null
                                },
                                onCancel = { editingId = null },
                            )
                        } else {
                            Text(workflow.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                workflow.stepIds.mapIndexed { index, id ->
                                    (index + 1).toString() + ". " +
                                        (state.keys.firstOrNull { it.id == id }?.label ?: "Missing key") +
                                        optionSummary(workflow.optionsFor(index))
                                }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DroidPrimaryButton(onClick = { viewModel.runWorkflow(workflow.id) }, enabled = !state.running) {
                                    Text("Run workflow")
                                }
                                DroidSecondaryButton(onClick = { editingId = workflow.id }, enabled = !state.running) {
                                    Text("Edit")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DroidSecondaryButton(onClick = { viewModel.exportWorkflows(workflow.id) }) {
                                    Text("Export")
                                }
                                DroidSecondaryButton(onClick = { confirmDeleteWorkflowId = workflow.id }) {
                                    Text("Delete")
                                }
                            }
                            val offeredNow = workflow.id in state.offeredToVictorLinux
                            DroidTextButton(onClick = { viewModel.setOfferedToVictorLinux(workflow.id, !offeredNow) }) {
                                Text(if (offeredNow) "Stop offering to VictorLinux" else "Offer to VictorLinux")
                            }
                            val schedule = state.scheduledIntervals[workflow.id]
                            Text(
                                "Scheduled review: " + when (schedule) {
                                    60 -> "Every hour"
                                    1440 -> "Daily"
                                    else -> "Off"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DroidSecondaryButton(onClick = { viewModel.setReviewInterval(workflow.id, 60) }) {
                                    Text("Hourly")
                                }
                                DroidSecondaryButton(onClick = { viewModel.setReviewInterval(workflow.id, 1440) }) {
                                    Text("Daily")
                                }
                                if (schedule != null) {
                                    DroidTextButton(onClick = { viewModel.setReviewInterval(workflow.id, null) }) {
                                        Text("Off")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        NewWorkflowCard(keys = state.keys, onSave = viewModel::addWorkflow)

        SectionLabel("Import and export")
        TransferCard(
            state = state,
            onExportAll = { viewModel.exportWorkflows(null) },
            onCloseExport = viewModel::closeExport,
            onCheckImport = viewModel::checkImport,
            onCancelImport = viewModel::cancelImport,
            onConfirmImport = viewModel::confirmImport,
        )

        SectionLabel("Keys")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.keys.isEmpty()) {
                    Text(
                        "No keys yet. Add one below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.keys.forEach { key ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(key.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            describe(key.action),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DroidPrimaryButton(onClick = { viewModel.runKey(key.id) }, enabled = !state.running) { Text("Run") }
                            DroidSecondaryButton(onClick = { confirmDeleteKeyId = key.id }) { Text("Delete") }
                        }
                    }
                }
            }
        }

        if (state.running || state.lastRun != null) {
            SectionLabel("Last run")
            DroidCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.running) {
                        Text("Waiting for your approval, then for the run to finish.", style = MaterialTheme.typography.bodySmall)
                        DroidSecondaryButton(onClick = viewModel::cancelRun) { Text("Cancel run") }
                    } else {
                        state.lastRun?.let { run ->
                            Text(state.lastRunLabel.orEmpty(), style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (run.succeeded) "Succeeded" else "Did not succeed",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(run.text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                        }
                    }
                }
            }
        }

        SectionLabel("New key")
        NewKeyCard(onSave = viewModel::addKey)

        SectionLabel("Allowed executables")
        AllowlistCard(
            entries = state.allowedExecutables,
            onAdd = viewModel::addAllowedExecutable,
            onRemove = viewModel::removeAllowedExecutable,
        )
    }

    confirmDeleteWorkflowId?.let { id ->
        val label = state.workflows.firstOrNull { it.id == id }?.label ?: "this workflow"
        ConfirmDialog(
            title = "Delete workflow?",
            text = "Delete '$label'? Its review reminder and any pending review are removed too. This cannot be undone.",
            confirmText = "Delete",
            onConfirm = {
                viewModel.deleteWorkflow(id)
                confirmDeleteWorkflowId = null
            },
            onDismiss = { confirmDeleteWorkflowId = null },
        )
    }
    if (confirmVictorLinux) {
        ConfirmDialog(
            title = "Allow VictorLinux requests?",
            text = "Your paired VictorLinux coordinator will be able to ask this phone to run workflows you offer. Nothing runs " +
                "without your approval on this phone, every step asks again, and you can turn this off at any time.",
            confirmText = "Allow",
            onConfirm = {
                confirmVictorLinux = false
                viewModel.setVictorLinuxRequestsEnabled(true)
            },
            onDismiss = { confirmVictorLinux = false },
        )
    }
    confirmDeleteKeyId?.let { id ->
        val label = state.keys.firstOrNull { it.id == id }?.label ?: "this key"
        ConfirmDialog(
            title = "Delete key?",
            text = "Delete '$label'? Workflows that use it will stop working until you edit them. This cannot be undone.",
            confirmText = "Delete",
            onConfirm = {
                viewModel.deleteKey(id)
                confirmDeleteKeyId = null
            },
            onDismiss = { confirmDeleteKeyId = null },
        )
    }
}

@Composable
private fun NewWorkflowCard(keys: List<AutomationKey>, onSave: (String, List<String>, List<VictorTaskerStepOptions>, Int) -> Unit) {
    DroidCard {
        WorkflowEditor(
            title = "New workflow",
            keys = keys,
            initialLabel = "",
            initialSteps = emptyList(),
            initialOptions = emptyList(),
            initialTotalSeconds = VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS,
            saveText = "Save workflow",
            onSave = onSave,
            onCancel = null,
        )
    }
}

/**
 * Name plus ordered steps. Steps can be added, moved up or down, and removed before saving. Each step has optional
 * controls: when it runs, how many tries, its time limit, and where to go after it works or fails (forward only).
 */
@Composable
private fun WorkflowEditor(
    title: String,
    keys: List<AutomationKey>,
    initialLabel: String,
    initialSteps: List<String>,
    initialOptions: List<VictorTaskerStepOptions>,
    initialTotalSeconds: Int,
    saveText: String,
    onSave: (String, List<String>, List<VictorTaskerStepOptions>, Int) -> Unit,
    onCancel: (() -> Unit)?,
) {
    var label by rememberSaveable(title, initialLabel) { mutableStateOf(initialLabel) }
    var steps by rememberSaveable(title, initialLabel) { mutableStateOf(initialSteps) }
    var options by rememberSaveable(title, initialLabel) { mutableStateOf(initialOptions.ifEmpty { initialSteps.map { VictorTaskerStepOptions() } }) }
    var totalSeconds by rememberSaveable(title, initialLabel) { mutableStateOf(initialTotalSeconds) }
    var expanded by rememberSaveable(title, initialLabel) { mutableStateOf(-1) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = label, onValueChange = { label = it }, label = { Text("Workflow name") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Text("Tap keys in the order they should run (maximum 32).", style = MaterialTheme.typography.bodySmall)
        keys.forEach { key ->
            DroidSecondaryButton(
                onClick = {
                    val next = VictorTaskerWorkflowEditing.addStep(steps, key.id)
                    if (next.size > steps.size) {
                        steps = next
                        options = options + VictorTaskerStepOptions()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Add step: " + key.label) }
        }
        if (steps.isEmpty()) {
            Text("No steps selected", style = MaterialTheme.typography.bodySmall)
        }
        steps.forEachIndexed { index, id ->
            val key = keys.firstOrNull { it.id == id }
            val stepOptions = options.getOrElse(index) { VictorTaskerStepOptions() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (index + 1).toString() + ". " + (key?.label ?: "Missing key") + optionSummary(stepOptions),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                DroidTextButton(
                    onClick = {
                        val moved = VictorTaskerWorkflowEditing.moveStep(steps, options, index, index - 1)
                        steps = moved.first
                        options = moved.second
                    },
                    enabled = index > 0,
                ) { Text("Up") }
                DroidTextButton(
                    onClick = {
                        val moved = VictorTaskerWorkflowEditing.moveStep(steps, options, index, index + 1)
                        steps = moved.first
                        options = moved.second
                    },
                    enabled = index < steps.lastIndex,
                ) { Text("Down") }
                DroidTextButton(onClick = {
                    steps = VictorTaskerWorkflowEditing.removeStep(steps, index)
                    options = options.filterIndexed { i, _ -> i != index }
                    expanded = -1
                }) { Text("Remove") }
            }
            DroidTextButton(onClick = { expanded = if (expanded == index) -1 else index }) {
                Text(if (expanded == index) "Hide step ${index + 1} options" else "Step ${index + 1} options")
            }
            if (expanded == index) {
                StepOptionsEditor(
                    index = index,
                    stepCount = steps.size,
                    isAi = key?.action is AutomationAction.Ai,
                    options = stepOptions,
                    onChange = { changed -> options = options.mapIndexed { i, o -> if (i == index) changed else o } },
                )
            }
        }
        if (steps.isNotEmpty()) {
            Text("Whole workflow time limit", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(300 to "5 min", 900 to "15 min", 1800 to "30 min", 3600 to "60 min").forEach { (seconds, text) ->
                    FilterChip(selected = totalSeconds == seconds, onClick = { totalSeconds = seconds }, label = { Text(text) })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DroidPrimaryButton(
                onClick = {
                    onSave(label, steps, options, totalSeconds)
                    if (onCancel == null) {
                        label = ""
                        steps = emptyList()
                        options = emptyList()
                        totalSeconds = VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS
                        expanded = -1
                    }
                },
                enabled = label.isNotBlank() && steps.isNotEmpty(),
            ) { Text(saveText) }
            onCancel?.let { cancel -> DroidSecondaryButton(onClick = cancel) { Text("Cancel") } }
        }
    }
}

@Composable
private fun StepOptionsEditor(
    index: Int,
    stepCount: Int,
    isAi: Boolean,
    options: VictorTaskerStepOptions,
    onChange: (VictorTaskerStepOptions) -> Unit,
) {
    var containsText by rememberSaveable(index) {
        mutableStateOf((options.condition as? VictorTaskerCondition.PreviousOutputContains)?.text.orEmpty())
    }
    var jumpText by rememberSaveable(index) {
        mutableStateOf((options.onFailure as? VictorTaskerRoute.GoTo)?.let { (it.stepIndex + 1).toString() }.orEmpty())
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 12.dp)) {
        if (index > 0) {
            Text("Run this step", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = options.condition == VictorTaskerCondition.Always,
                    onClick = { onChange(options.copy(condition = VictorTaskerCondition.Always)) },
                    label = { Text("Always") },
                )
                FilterChip(
                    selected = options.condition == VictorTaskerCondition.PreviousSucceeded,
                    onClick = { onChange(options.copy(condition = VictorTaskerCondition.PreviousSucceeded)) },
                    label = { Text("If previous worked") },
                )
                FilterChip(
                    selected = options.condition == VictorTaskerCondition.PreviousFailed,
                    onClick = { onChange(options.copy(condition = VictorTaskerCondition.PreviousFailed)) },
                    label = { Text("If previous failed") },
                )
            }
            OutlinedTextField(
                value = containsText,
                onValueChange = {
                    containsText = it.take(VictorTaskerStepOptions.MAX_CONDITION_TEXT_CHARS)
                    val condition = if (containsText.isBlank()) VictorTaskerCondition.Always else VictorTaskerCondition.PreviousOutputContains(containsText)
                    onChange(options.copy(condition = condition))
                },
                label = { Text("Or: only if previous output contains") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(if (isAi) "Tries: AI steps run once" else "Tries (each try asks for approval)", style = MaterialTheme.typography.bodySmall)
        if (!isAi) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..VictorTaskerStepOptions.MAX_ATTEMPTS).forEach { tries ->
                    FilterChip(selected = options.maxAttempts == tries, onClick = { onChange(options.copy(maxAttempts = tries)) }, label = { Text(tries.toString()) })
                }
            }
        }
        Text("Step time limit (includes waiting for approval)", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(30 to "30 s", 120 to "2 min", 300 to "5 min", 900 to "15 min").forEach { (seconds, text) ->
                FilterChip(selected = options.timeoutSeconds == seconds, onClick = { onChange(options.copy(timeoutSeconds = seconds)) }, label = { Text(text) })
            }
        }
        Text("If it works", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = options.onSuccess == VictorTaskerRoute.Next,
                onClick = { onChange(options.copy(onSuccess = VictorTaskerRoute.Next)) },
                label = { Text("Next step") },
            )
            FilterChip(
                selected = options.onSuccess == VictorTaskerRoute.Stop,
                onClick = { onChange(options.copy(onSuccess = VictorTaskerRoute.Stop)) },
                label = { Text("End workflow") },
            )
        }
        Text("If it fails", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = options.onFailure == VictorTaskerRoute.Stop,
                onClick = {
                    jumpText = ""
                    onChange(options.copy(onFailure = VictorTaskerRoute.Stop))
                },
                label = { Text("Stop") },
            )
            FilterChip(
                selected = options.onFailure == VictorTaskerRoute.Next,
                onClick = {
                    jumpText = ""
                    onChange(options.copy(onFailure = VictorTaskerRoute.Next))
                },
                label = { Text("Continue") },
            )
        }
        if (index < stepCount - 1) {
            OutlinedTextField(
                value = jumpText,
                onValueChange = { raw ->
                    jumpText = raw.filter { it.isDigit() }.take(2)
                    val target = jumpText.toIntOrNull()
                    if (target != null && target - 1 > index && target <= stepCount) {
                        onChange(options.copy(onFailure = VictorTaskerRoute.GoTo(target - 1)))
                    }
                },
                label = { Text("Or jump to a later step number (${index + 2}–$stepCount)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Short words after a step name when it has non-default controls. */
private fun optionSummary(options: VictorTaskerStepOptions): String {
    if (options.isDefault) return ""
    val parts = buildList {
        when (val c = options.condition) {
            VictorTaskerCondition.Always -> Unit
            VictorTaskerCondition.PreviousSucceeded -> add("if previous worked")
            VictorTaskerCondition.PreviousFailed -> add("if previous failed")
            is VictorTaskerCondition.PreviousOutputContains -> add("if output has \"" + c.text + "\"")
        }
        if (options.maxAttempts > 1) add(options.maxAttempts.toString() + " tries")
        if (options.timeoutSeconds != VictorTaskerStepOptions.DEFAULT_STEP_TIMEOUT_SECONDS) add(options.timeoutSeconds.toString() + "s limit")
        if (options.onSuccess == VictorTaskerRoute.Stop) add("ends if it works")
        when (val f = options.onFailure) {
            VictorTaskerRoute.Next -> add("continues if it fails")
            is VictorTaskerRoute.GoTo -> add("on fail go to " + (f.stepIndex + 1))
            VictorTaskerRoute.Stop -> Unit
        }
    }
    return if (parts.isEmpty()) "" else " (" + parts.joinToString(", ") + ")"
}

/**
 * Export shows JSON the owner can select or share. Import checks pasted JSON first and shows what it would add;
 * replacing workflows with the same name asks again. Nothing imported runs or gets a reminder.
 */
@Composable
private fun TransferCard(
    state: AutomationUiState,
    onExportAll: () -> Unit,
    onCloseExport: () -> Unit,
    onCheckImport: (String) -> Unit,
    onCancelImport: () -> Unit,
    onConfirmImport: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var importText by rememberSaveable { mutableStateOf("") }
    var confirmReplace by rememberSaveable { mutableStateOf(false) }
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Export saves workflows and their steps as JSON. API keys, allowed executables and reminders are never " +
                    "included, and a step that looks like it holds a password or key blocks the export.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DroidSecondaryButton(onClick = onExportAll, enabled = state.workflows.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text("Export all workflows")
            }
            state.exportText?.let { json ->
                SelectionContainer {
                    Text(
                        json,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DroidPrimaryButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, json)
                        runCatching { context.startActivity(Intent.createChooser(send, "Share workflows")) }
                    }) { Text("Share") }
                    DroidSecondaryButton(onClick = onCloseExport) { Text("Close") }
                }
            }
            Text(
                "Import checks the file first. Imported workflows never run on their own, get no reminder, and shell steps " +
                    "still need their executable allowed and your approval.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = importText,
                onValueChange = { importText = it },
                label = { Text("Paste exported JSON") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            DroidSecondaryButton(onClick = { onCheckImport(importText) }, enabled = importText.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Check import")
            }
            state.importReview?.let { review ->
                val preview = review.preview
                Text(
                    "Ready to import " + preview.workflowLabels.size + " workflow(s), " + preview.stepCount + " step(s): " +
                        preview.workflowLabels.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (preview.executablesNeedingAllow.isNotEmpty()) {
                    Text(
                        "Not allowed yet (steps will be refused until you allow them): " +
                            preview.executablesNeedingAllow.sorted().joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (preview.conflictLabels.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(onClick = {
                            onConfirmImport(false)
                            importText = ""
                        }) { Text("Import") }
                        DroidSecondaryButton(onClick = onCancelImport) { Text("Cancel") }
                    }
                } else {
                    Text(
                        "Same name as an existing workflow: " + preview.conflictLabels.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(onClick = {
                            onConfirmImport(false)
                            importText = ""
                        }) { Text("Import as copies") }
                        DroidSecondaryButton(onClick = { confirmReplace = true }) { Text("Replace existing") }
                    }
                    DroidTextButton(onClick = onCancelImport) { Text("Cancel") }
                }
                if (confirmReplace) {
                    ConfirmDialog(
                        title = "Replace workflows?",
                        text = "Overwrite the steps of " + preview.conflictLabels.size + " existing workflow(s) with the imported ones? " +
                            "Their review reminders are turned off. This cannot be undone.",
                        confirmText = "Replace",
                        onConfirm = {
                            confirmReplace = false
                            onConfirmImport(true)
                            importText = ""
                        },
                        onDismiss = { confirmReplace = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirmText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { DroidTextButton(onClick = onConfirm) { Text(confirmText) } },
        dismissButton = { DroidTextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun NewKeyCard(onSave: (label: String, shell: Boolean, executable: String, args: String, slashCommand: String) -> Unit) {
    var shell by rememberSaveable { mutableStateOf(true) }
    var label by rememberSaveable { mutableStateOf("") }
    var executable by rememberSaveable { mutableStateOf("") }
    var args by rememberSaveable { mutableStateOf("") }
    var slashCommand by rememberSaveable { mutableStateOf("") }
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = shell, onClick = { shell = true }, label = { Text("Shell command") })
                FilterChip(selected = !shell, onClick = { shell = false }, label = { Text("AI slash command") })
            }
            if (shell) {
                OutlinedTextField(
                    value = executable,
                    onValueChange = { executable = it },
                    label = { Text("Executable (must be allowed below)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = args,
                    onValueChange = { args = it },
                    label = { Text("Arguments, separated by spaces") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                OutlinedTextField(
                    value = slashCommand,
                    onValueChange = { slashCommand = it },
                    label = { Text("Slash command, e.g. /claude Summarise my notes") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            DroidPrimaryButton(
                onClick = { onSave(label, shell, executable, args, slashCommand) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save key") }
        }
    }
}

@Composable
private fun AllowlistCard(entries: Set<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    var newEntry by rememberSaveable { mutableStateOf("") }
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "A shell key can run only an executable listed here, and the name must match the key's executable exactly. " +
                    "Nothing runs while this list is empty.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entries.isEmpty()) {
                Text("No executables allowed yet.", style = MaterialTheme.typography.bodySmall)
            }
            entries.sorted().forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entry,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                    DroidTextButton(onClick = { onRemove(entry) }) { Text("Remove") }
                }
            }
            OutlinedTextField(
                value = newEntry,
                onValueChange = { newEntry = it },
                label = { Text("Executable") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            DroidSecondaryButton(onClick = { onAdd(newEntry) }, modifier = Modifier.fillMaxWidth()) { Text("Allow executable") }
        }
    }
}

private fun describe(action: AutomationAction): String = when (action) {
    is AutomationAction.Shell -> listOf("Shell:", action.executable, action.args).filter { it.isNotBlank() }.joinToString(" ")
    is AutomationAction.Ai -> "AI, ${CloudProviderCatalog.byId(action.providerId)?.label ?: action.providerId}: ${action.prompt}"
}

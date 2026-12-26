package ai.droidcommand.app.supervised

import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.triggers.TriggerNavInbox
import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidDangerButton
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.screen.supervised.FirstStepCheckState
import ai.droidcommand.screen.supervised.PhoneRecording
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun SupervisedScreen(viewModel: SupervisedViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        // From an event-trigger notification tap: pre-fill only. The owner still taps Start.
        TriggerNavInbox.consumeGoal()?.let(viewModel::setGoal)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onUiForeground(true)
                Lifecycle.Event.ON_STOP -> viewModel.onUiForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onUiForeground(false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("supervised_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("Supervised phone control", ScreenHelpCatalog.SUPERVISED_PHONE)
        Text(
            if (!ui.enabled) {
                "Off. Turn it on under Advanced → Built-in features. Nothing is tapped until you do, and every step still waits for you."
            } else if (!ui.available) {
                ui.unavailable
            } else {
                "Your selected model receives screen labels and your goal. A remote provider receives them off this phone. " +
                    if (ui.autoScroll) {
                        "Vertical scrolling can run while the floating Stop button is available. You approve other steps."
                    } else {
                        "You approve every step."
                    }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ui.enabled && !ui.available) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(
                    onClick = { openAccessibilitySettings(context) },
                    modifier = Modifier.testTag("supervised_open_accessibility"),
                ) { Text("Open Accessibility settings") }
                DroidTextButton(
                    onClick = viewModel::refresh,
                    modifier = Modifier.testTag("supervised_check_again"),
                ) { Text("Check again") }
            }
        }
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (ui.status.isNotBlank()) {
            Text(ui.status, style = MaterialTheme.typography.bodySmall)
        }

        if (ui.enabled && ui.available) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = ui.previews, onCheckedChange = viewModel::setPreviews, enabled = !ui.running && !ui.busy)
                Text("Local screenshot previews (Android 11+ Accessibility). Up to 10 images in the app cache. May include private content.", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = ui.goal,
                onValueChange = viewModel::setGoal,
                modifier = Modifier.fillMaxWidth().testTag("supervised_goal"),
                label = { Text("Goal") },
                minLines = 2,
                enabled = !ui.running && !ui.busy,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                DroidPrimaryButton(
                    onClick = {
                        viewModel.start(
                            hideApp = { activity?.moveTaskToBack(true) },
                            showApp = { bringAppForward(context) },
                        )
                    },
                    enabled = !ui.busy && !ui.running && ui.goal.isNotBlank(),
                    modifier = Modifier.testTag("supervised_start"),
                ) { Text("Start") }
            }
        }

        DroidDangerButton(
            onClick = viewModel::stop,
            enabled = ui.running || ui.pending != null || ui.previewingReplay,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("supervised_stop"),
        ) { Text("Stop") }

        if (ui.previewingReplay && ui.replaySteps.isNotEmpty()) {
            DroidCard(modifier = Modifier.testTag("replay_preview_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Replay these steps?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Check the whole list. Then tap Replay. You still approve each step on a card. Nothing runs in the background.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    ui.replaySteps.forEach { step ->
                        Text("${step.index}. ${step.summary()}", style = MaterialTheme.typography.bodySmall)
                    }
                    ScreenCheckAction(ui, viewModel, activity, context)
                    DroidPrimaryButton(
                        onClick = {
                            viewModel.confirmReplay(
                                hideApp = { activity?.moveTaskToBack(true) },
                                showApp = { bringAppForward(context) },
                            )
                        },
                        enabled = !ui.busy,
                        modifier = Modifier.fillMaxWidth().testTag("replay_confirm"),
                    ) { Text("Replay") }
                }
            }
        }

        ui.pending?.let { pending ->
            DroidCard(modifier = Modifier.testTag("supervised_approval_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Approve this step?", style = MaterialTheme.typography.titleMedium)
                    Text("Step ${pending.index}", style = MaterialTheme.typography.bodySmall)
                    Text(pending.approvalText(), style = MaterialTheme.typography.bodyMedium)
                    ui.screenshotOmittedNotice?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("supervised_screenshot_omitted"))
                    }
                    Thumb(ui.beforePath, "Before")
                    DroidPrimaryButton(
                        onClick = {
                            viewModel.approve(
                                hideApp = { activity?.moveTaskToBack(true) },
                                showApp = { bringAppForward(context) },
                            )
                        },
                        enabled = !ui.busy,
                        modifier = Modifier.fillMaxWidth().testTag("supervised_approve"),
                    ) { Text("Approve this step") }
                }
            }
        }

        if (ui.afterPath != null) {
            SectionLabel("After")
            Thumb(ui.afterPath, "After")
        } else if (ui.pending == null) {
            ui.screenshotOmittedNotice?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("supervised_screenshot_omitted_after"))
            }
        }

        if (ui.recordAndReplay && ui.canSave) {
            SectionLabel("Save this run")
            DroidCard(modifier = Modifier.testTag("recording_save_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Save ${ui.capturedCount} steps as a recording. Replay later with no AI. You still approve each step.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = ui.saveName,
                        onValueChange = viewModel::setSaveName,
                        modifier = Modifier.fillMaxWidth().testTag("recording_save_name"),
                        label = { Text("Name") },
                    )
                    DroidPrimaryButton(
                        onClick = viewModel::saveRecording,
                        modifier = Modifier.fillMaxWidth().testTag("recording_save"),
                    ) { Text("Save recording") }
                }
            }
        }

        if (ui.recordAndReplay) {
            RecordingsSection(ui, viewModel)
        }

        if (ui.history.isNotEmpty()) {
            SectionLabel("Log on this phone")
            ui.history.take(10).forEach { row ->
                DroidCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Step ${row.stepIndex}: ${row.proposed}", style = MaterialTheme.typography.bodySmall)
                        Text("${row.approval} — ${row.result}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    ui.confirmDeleteId?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text("Delete this recording?") },
            text = { Text("This removes it from this phone. It cannot be undone.") },
            confirmButton = { DroidPrimaryButton(onClick = viewModel::confirmDelete) { Text("Delete") } },
            dismissButton = { DroidTextButton(onClick = viewModel::dismissDelete) { Text("Cancel") } },
        )
    }
    ui.renameId?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissRename,
            title = { Text("Rename recording") },
            text = {
                OutlinedTextField(
                    value = ui.renameText,
                    onValueChange = viewModel::setRenameText,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth().testTag("recording_rename_field"),
                )
            },
            confirmButton = { DroidPrimaryButton(onClick = viewModel::confirmRename) { Text("Save") } },
            dismissButton = { DroidTextButton(onClick = viewModel::dismissRename) { Text("Cancel") } },
        )
    }
    ui.exportJson?.let { json ->
        AlertDialog(
            onDismissRequest = viewModel::dismissExport,
            title = { Text("Export (plain JSON)") },
            text = {
                Text(
                    json,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("recording_export_json"),
                )
            },
            confirmButton = { DroidTextButton(onClick = viewModel::dismissExport) { Text("Close") } },
        )
    }
}

@Composable
private fun RecordingsSection(ui: SupervisedUi, viewModel: SupervisedViewModel) {
    SectionLabel("Recordings")
    Text(
        "Saved on this phone. Replay uses no AI. You see the whole list, then approve each step. If the screen does not match, replay stops.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (ui.replaySteps.isNotEmpty() && !ui.previewingReplay) {
        DroidCard(modifier = Modifier.testTag("recording_steps_card")) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Steps", style = MaterialTheme.typography.titleSmall)
                ui.replaySteps.forEach { step ->
                    Text("${step.index}. ${step.summary()}", style = MaterialTheme.typography.bodySmall)
                }
                val context = LocalContext.current
                val activity = context as? Activity
                ScreenCheckAction(ui, viewModel, activity, context)
            }
        }
    }
    ui.recordings.forEach { recording ->
        RecordingRow(recording, viewModel, enabled = !ui.running && !ui.busy)
    }
    OutlinedTextField(
        value = ui.importJson,
        onValueChange = viewModel::setImportJson,
        modifier = Modifier.fillMaxWidth().testTag("recording_import_json"),
        label = { Text("Paste a recording JSON") },
        minLines = 3,
        enabled = !ui.running,
    )
    DroidPrimaryButton(
        onClick = viewModel::importRecording,
        enabled = ui.importJson.isNotBlank() && !ui.running,
        modifier = Modifier.fillMaxWidth().testTag("recording_import"),
    ) { Text("Import (starts off)") }
}

@Composable
private fun RecordingRow(recording: PhoneRecording, viewModel: SupervisedViewModel, enabled: Boolean) {
    DroidCard(modifier = Modifier.testTag("recording_row_${recording.id}")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(recording.name, style = MaterialTheme.typography.titleSmall)
            Text(
                "${recording.steps.size} steps" + if (recording.imported) " · imported" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("On", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = recording.enabled,
                    onCheckedChange = { viewModel.setRecordingEnabled(recording.id, it) },
                    enabled = enabled,
                    modifier = Modifier.testTag("recording_enabled_${recording.id}"),
                )
            }
            DroidTextButton(
                onClick = { viewModel.beginReplay(recording.id) },
                enabled = enabled,
                modifier = Modifier.testTag("recording_show_${recording.id}"),
            ) { Text("Show steps") }
            DroidPrimaryButton(
                onClick = { viewModel.startReplay(recording.id) },
                enabled = enabled && recording.enabled,
                modifier = Modifier.testTag("recording_replay_${recording.id}"),
            ) { Text("Replay") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidTextButton(onClick = { viewModel.beginRename(recording.id) }, enabled = enabled) { Text("Rename") }
                DroidTextButton(onClick = { viewModel.exportRecording(recording.id) }, enabled = enabled) { Text("Export") }
                DroidTextButton(onClick = { viewModel.requestDelete(recording.id) }, enabled = enabled) { Text("Delete") }
            }
        }
    }
}

private fun bringAppForward(context: Context) {
    val intent = Intent(context, MainActivity::class.java).addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
    )
    context.startActivity(intent)
}

@Composable
private fun Thumb(path: String?, label: String) {
    if (path.isNullOrBlank()) return
    val bitmap = remember(path) {
        runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
    }
    if (bitmap == null) {
        Text("$label screenshot saved on this phone.", style = MaterialTheme.typography.bodySmall)
        return
    }
    Image(
        bitmap = bitmap,
        contentDescription = "$label screenshot",
        modifier = Modifier.fillMaxWidth().height(120.dp).testTag("supervised_thumb_$label"),
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun ScreenCheckAction(
    ui: SupervisedUi,
    viewModel: SupervisedViewModel,
    activity: Activity?,
    context: Context,
) {
    val recordingId = ui.openedRecordingId ?: return
    DroidTextButton(
        onClick = {
            viewModel.checkCurrentScreen(
                id = recordingId,
                hideApp = { activity?.moveTaskToBack(true) },
                showApp = { bringAppForward(context) },
            )
        },
        enabled = ui.enabled && !ui.busy && ui.pending == null,
        modifier = Modifier.fillMaxWidth().testTag("recording_check_screen"),
    ) { Text("Check current screen") }
    Text(
        "This is only a look. Replay will check again, and you still approve each step.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ui.screenCheck?.let { result ->
        val color = when (result.state) {
            FirstStepCheckState.MATCHES -> MaterialTheme.colorScheme.primary
            FirstStepCheckState.DOES_NOT_MATCH -> MaterialTheme.colorScheme.error
            FirstStepCheckState.CANNOT_CHECK -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(
            result.message(),
            color = color,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("recording_check_result"),
        )
    }
}

/** Android's own Accessibility list, where the owner turns DroidCommand screen control on or off. This app cannot. */
private fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

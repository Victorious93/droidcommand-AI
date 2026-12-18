package ai.droidcommand.app.checkins

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidDangerButton
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.checkins.CheckIn
import ai.droidcommand.checkins.CheckInLimits
import ai.droidcommand.checkins.CheckInNote
import ai.droidcommand.checkins.CheckInSchedule
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

@Composable
fun CheckInScreen(viewModel: CheckInViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val noteId by CheckInNavInbox.state.collectAsState()
    LaunchedEffect(noteId) {
        CheckInNavInbox.consume()?.let { id ->
            viewModel.refresh()
            viewModel.openNote(id)
        }
    }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var daily by rememberSaveable { mutableStateOf(true) }
    var hour by rememberSaveable { mutableStateOf("9") }
    var minute by rememberSaveable { mutableStateOf("0") }
    var hours by rememberSaveable { mutableStateOf("6") }

    fun closeEditor() {
        editorOpen = false
        editingId = null
        prompt = ""
        daily = true
        hour = "9"
        minute = "0"
        hours = "6"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("checkins_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("Scheduled check-ins", ScreenHelpCatalog.CHECK_INS)
        Text(
            if (ui.enabled) {
                "On. A check-in runs the prompt and shows the result as a notification and a note here. " +
                    "It cannot send messages, run tools, or change anything."
            } else {
                "Off. Turn it on under Advanced → Built-in features. Existing notes stay here; nothing is scheduled."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        ui.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        if (editorOpen) {
            DroidCard(modifier = Modifier.testTag("checkins_editor")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (editingId == null) "New check-in" else "Edit check-in", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it.take(CheckInLimits.MAX_PROMPT_CHARS) },
                        modifier = Modifier.fillMaxWidth().testTag("checkins_prompt"),
                        label = { Text("Prompt") },
                        minLines = 2,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = daily, onClick = { daily = true }, label = { Text("Daily") })
                        FilterChip(selected = !daily, onClick = { daily = false }, label = { Text("Every N hours") })
                    }
                    if (daily) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = hour,
                                onValueChange = { hour = it.filter(Char::isDigit).take(2) },
                                modifier = Modifier.weight(1f).testTag("checkins_hour"),
                                label = { Text("Hour (0–23)") },
                            )
                            OutlinedTextField(
                                value = minute,
                                onValueChange = { minute = it.filter(Char::isDigit).take(2) },
                                modifier = Modifier.weight(1f).testTag("checkins_minute"),
                                label = { Text("Minute") },
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = hours,
                            onValueChange = { hours = it.filter(Char::isDigit).take(3) },
                            modifier = Modifier.fillMaxWidth().testTag("checkins_hours"),
                            label = { Text("Every N hours (min ${CheckInLimits.MIN_INTERVAL_HOURS})") },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(
                            onClick = {
                                val schedule = if (daily) {
                                    CheckInSchedule.DailyAt(hour.toIntOrNull() ?: -1, minute.toIntOrNull() ?: -1)
                                } else {
                                    CheckInSchedule.EveryHours(hours.toIntOrNull() ?: 0)
                                }
                                val id = editingId
                                val saved = if (id == null) {
                                    viewModel.create(prompt, schedule)
                                } else {
                                    val paused = ui.items.firstOrNull { it.id == id }?.paused ?: false
                                    viewModel.update(id, prompt, schedule, paused)
                                }
                                if (saved) closeEditor()
                            },
                        ) { Text("Save") }
                        DroidTextButton(onClick = { closeEditor() }) { Text("Cancel") }
                    }
                }
            }
        } else {
            DroidPrimaryButton(
                onClick = { editorOpen = true },
                enabled = !viewModel.atCap(),
                modifier = Modifier.testTag("checkins_add"),
            ) { Text(if (viewModel.atCap()) "Limit of ${CheckInLimits.MAX_CHECK_INS} reached" else "Add check-in") }
        }

        SectionLabel("Check-ins")
        if (ui.items.isEmpty()) {
            Text("None yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            ui.items.forEach { item ->
                CheckInCard(
                    item = item,
                    enabled = ui.enabled,
                    onPause = { on -> viewModel.pause(item.id, on) },
                    onEdit = {
                        editingId = item.id
                        prompt = item.prompt
                        when (val schedule = item.schedule) {
                            is CheckInSchedule.DailyAt -> {
                                daily = true
                                hour = schedule.hour.toString()
                                minute = schedule.minute.toString()
                            }
                            is CheckInSchedule.EveryHours -> {
                                daily = false
                                hours = schedule.hours.toString()
                            }
                        }
                        editorOpen = true
                    },
                    onDelete = { viewModel.askDelete(item.id) },
                )
            }
        }

        SectionLabel("History")
        if (ui.history.isEmpty()) {
            Text("No results yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            ui.history.forEach { note ->
                DroidCard(
                    modifier = Modifier.testTag("checkins_note_${note.id}"),
                    onClick = { viewModel.openNote(note.id) },
                ) {
                    Text(if (note.ok) "Check-in" else "Failed", style = MaterialTheme.typography.titleSmall)
                    Text(note.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(note.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                    note.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }

    ui.pendingDeleteId?.let { id ->
        val label = ui.items.firstOrNull { it.id == id }?.prompt ?: "this check-in"
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete this check-in?") },
            text = { Text("\"$label\" will be removed. Past notes stay in History. This cannot be undone.") },
            confirmButton = { DroidDangerButton(onClick = viewModel::confirmDelete) { Text("Delete") } },
            dismissButton = { DroidTextButton(onClick = viewModel::cancelDelete) { Text("Cancel") } },
        )
    }
    viewModel.selectedNote()?.let { note ->
        AlertDialog(
            onDismissRequest = viewModel::closeNote,
            title = { Text(if (note.ok) "Check-in" else "Check-in failed") },
            text = { CheckInNoteBody(note) },
            confirmButton = { DroidTextButton(onClick = viewModel::closeNote) { Text("Close") } },
        )
    }
}

@Composable
private fun CheckInCard(
    item: CheckIn,
    enabled: Boolean,
    onPause: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    DroidCard(modifier = Modifier.testTag("checkins_item_${item.id}")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.prompt, style = MaterialTheme.typography.titleMedium)
            Text(scheduleLabel(item.schedule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!enabled) {
                Text("Scheduling is off.", style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(if (item.paused) "Paused" else "On")
                Switch(checked = !item.paused && enabled, onCheckedChange = { on -> onPause(!on) }, enabled = enabled)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidSecondaryButton(onClick = onEdit) { Text("Edit") }
                DroidTextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun CheckInNoteBody(note: CheckInNote) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(note.prompt, style = MaterialTheme.typography.bodySmall)
        Text(note.text, style = MaterialTheme.typography.bodyMedium)
        note.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun scheduleLabel(schedule: CheckInSchedule): String = when (schedule) {
    is CheckInSchedule.DailyAt -> "Daily at %02d:%02d".format(schedule.hour, schedule.minute)
    is CheckInSchedule.EveryHours -> if (schedule.hours == 1) "Every hour" else "Every ${schedule.hours} hours"
}

package ai.droidcommand.app.triggers

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidDangerButton
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import ai.droidcommand.quickcommands.QuickActions
import ai.droidcommand.triggers.TriggerAction
import ai.droidcommand.triggers.TriggerCondition
import ai.droidcommand.triggers.TriggerLimits
import ai.droidcommand.triggers.TriggerRule
import ai.droidcommand.triggers.TriggerValidator
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.text.DateFormat
import java.util.Date

private enum class WhenKind { NOTIFICATION, PLUGGED, UNPLUGGED }
private enum class DoKind { QUICK, SPEAK, TASK }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TriggerScreen(viewModel: TriggerViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        TriggerNavInbox.consume()
        viewModel.refresh()
    }

    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var whenKind by rememberSaveable { mutableStateOf(WhenKind.NOTIFICATION) }
    var pkg by rememberSaveable { mutableStateOf("") }
    var contains by rememberSaveable { mutableStateOf("") }
    var doKind by rememberSaveable { mutableStateOf(DoKind.SPEAK) }
    var actionId by rememberSaveable { mutableStateOf(QuickActions.FLASHLIGHT_ON.id) }
    var noAsk by rememberSaveable { mutableStateOf(false) }
    var goal by rememberSaveable { mutableStateOf("") }

    fun closeEditor() {
        editorOpen = false
        name = ""
        whenKind = WhenKind.NOTIFICATION
        pkg = ""
        contains = ""
        doKind = DoKind.SPEAK
        actionId = QuickActions.FLASHLIGHT_ON.id
        noAsk = false
        goal = ""
        viewModel.clearError()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("triggers_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitleWithHelp("Event triggers", ScreenHelpCatalog.EVENT_TRIGGERS)
        Text(
            if (ui.enabled) {
                "On. Triggers never send messages, call, or pay. Only flashlight, volume, and battery can run without asking."
            } else {
                "Off. Turn it on under Advanced → Built-in features. Saved triggers stay here and do nothing."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ui.hasAccess) {
            DroidCard(modifier = Modifier.testTag("triggers_access")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Notification access is off", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Triggers can only see notifications and the charger after you allow DroidCommand-AI under " +
                            "Notification access. Notification text stays on this phone and is never saved.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    DroidSecondaryButton(onClick = {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        } catch (_: ActivityNotFoundException) {
                            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text("Open Notification access") }
                    DroidTextButton(onClick = viewModel::refresh) { Text("Check again") }
                }
            }
        }
        if (!ui.canNotify) {
            Text(
                "This app's notifications are off, so Do it offers will not show.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        if (editorOpen) {
            DroidCard(modifier = Modifier.testTag("triggers_editor")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("New trigger", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(TriggerLimits.MAX_NAME_CHARS) },
                        modifier = Modifier.fillMaxWidth().testTag("triggers_name"),
                        label = { Text("Name") },
                        singleLine = true,
                    )
                    Text("When", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = whenKind == WhenKind.NOTIFICATION, onClick = { whenKind = WhenKind.NOTIFICATION }, label = { Text("App notifies") })
                        FilterChip(selected = whenKind == WhenKind.PLUGGED, onClick = {
                            whenKind = WhenKind.PLUGGED
                            if (doKind == DoKind.SPEAK) doKind = DoKind.QUICK
                        }, label = { Text("Charger in") })
                        FilterChip(selected = whenKind == WhenKind.UNPLUGGED, onClick = {
                            whenKind = WhenKind.UNPLUGGED
                            if (doKind == DoKind.SPEAK) doKind = DoKind.QUICK
                        }, label = { Text("Charger out") })
                    }
                    if (whenKind == WhenKind.NOTIFICATION) {
                        OutlinedTextField(
                            value = pkg,
                            onValueChange = { pkg = it.trim().take(120) },
                            modifier = Modifier.fillMaxWidth().testTag("triggers_package"),
                            label = { Text("App package (for texts, your SMS app)") },
                            placeholder = { Text("com.google.android.apps.messaging") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = contains,
                            onValueChange = { contains = it.take(TriggerLimits.MAX_CONTAINS_CHARS) },
                            modifier = Modifier.fillMaxWidth().testTag("triggers_contains"),
                            label = { Text("Only if it contains (optional)") },
                            singleLine = true,
                        )
                    }
                    Text("Then", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (whenKind == WhenKind.NOTIFICATION) {
                            FilterChip(selected = doKind == DoKind.SPEAK, onClick = { doKind = DoKind.SPEAK }, label = { Text("Read it aloud") })
                        }
                        FilterChip(selected = doKind == DoKind.QUICK, onClick = { doKind = DoKind.QUICK }, label = { Text("Quick command") })
                        FilterChip(selected = doKind == DoKind.TASK, onClick = { doKind = DoKind.TASK }, label = { Text("Offer a phone task") })
                    }
                    when (doKind) {
                        DoKind.QUICK -> {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuickActions.all.forEach { spec ->
                                    FilterChip(selected = actionId == spec.id, onClick = { actionId = spec.id }, label = { Text(spec.label) })
                                }
                            }
                            if (TriggerValidator.canRunWithoutAsking(actionId)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = noAsk, onCheckedChange = { noAsk = it }, modifier = Modifier.testTag("triggers_no_ask"))
                                    Text("Run without asking", style = MaterialTheme.typography.bodyMedium)
                                }
                            } else {
                                Text(
                                    "You will get a notification with a Do it button.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        DoKind.TASK -> {
                            OutlinedTextField(
                                value = goal,
                                onValueChange = { goal = it.take(TriggerLimits.MAX_GOAL_CHARS) },
                                modifier = Modifier.fillMaxWidth().testTag("triggers_goal"),
                                label = { Text("Phone task") },
                                minLines = 2,
                            )
                            Text(
                                "Tapping the notification opens Phone control with this filled in. You tap Start and approve steps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DoKind.SPEAK -> Unit
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DroidPrimaryButton(
                            onClick = {
                                val condition = when (whenKind) {
                                    WhenKind.NOTIFICATION -> TriggerCondition.NotificationFrom(pkg, contains)
                                    WhenKind.PLUGGED -> TriggerCondition.PowerChange(connected = true)
                                    WhenKind.UNPLUGGED -> TriggerCondition.PowerChange(connected = false)
                                }
                                val action = when (doKind) {
                                    DoKind.QUICK -> TriggerAction.QuickCommand(actionId, noAsk)
                                    DoKind.SPEAK -> TriggerAction.SpeakNotification
                                    DoKind.TASK -> TriggerAction.OfferPhoneTask(goal)
                                }
                                if (viewModel.create(name, condition, action)) closeEditor()
                            },
                            modifier = Modifier.testTag("triggers_save"),
                        ) { Text("Save") }
                        DroidTextButton(onClick = { closeEditor() }) { Text("Cancel") }
                    }
                }
            }
        } else {
            DroidPrimaryButton(
                onClick = { editorOpen = true },
                enabled = !viewModel.atCap(),
                modifier = Modifier.testTag("triggers_add"),
            ) { Text(if (viewModel.atCap()) "Limit of ${TriggerLimits.MAX_RULES} reached" else "Add trigger") }
        }

        SectionLabel("Triggers")
        if (ui.items.isEmpty()) {
            Text("None yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            ui.items.forEach { rule ->
                TriggerCard(
                    rule = rule,
                    enabled = ui.enabled,
                    onPause = { paused -> viewModel.pause(rule.id, paused) },
                    onDelete = { viewModel.askDelete(rule.id) },
                )
            }
        }

        SectionLabel("Recent")
        if (ui.history.isEmpty()) {
            Text(
                "Nothing yet. This list is kept only while the app runs and never holds notification text.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val format = DateFormat.getTimeInstance(DateFormat.SHORT)
            ui.history.take(30).forEach { firing ->
                Text(
                    "${format.format(Date(firing.atMillis))} · ${firing.ruleName}: ${firing.detail}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    ui.pendingDeleteId?.let { id ->
        val label = ui.items.firstOrNull { it.id == id }?.name ?: "this trigger"
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete this trigger?") },
            text = { Text("\"$label\" will be removed. This cannot be undone.") },
            confirmButton = { DroidDangerButton(onClick = viewModel::confirmDelete) { Text("Delete") } },
            dismissButton = { DroidTextButton(onClick = viewModel::cancelDelete) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TriggerCard(rule: TriggerRule, enabled: Boolean, onPause: (Boolean) -> Unit, onDelete: () -> Unit) {
    DroidCard(modifier = Modifier.testTag("triggers_item_${rule.id}")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(rule.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "${whenLabel(rule.condition)} → ${doLabel(rule.action)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (rule.paused) "Paused" else "On")
                Switch(checked = !rule.paused && enabled, onCheckedChange = { on -> onPause(!on) }, enabled = enabled)
            }
            DroidTextButton(onClick = onDelete) { Text("Delete") }
        }
    }
}

internal fun whenLabel(condition: TriggerCondition): String = when (condition) {
    is TriggerCondition.NotificationFrom ->
        "When ${condition.packageName} notifies" + if (condition.contains.isBlank()) "" else " with \"${condition.contains}\""
    is TriggerCondition.PowerChange -> if (condition.connected) "When the charger is plugged in" else "When the charger is unplugged"
}

internal fun doLabel(action: TriggerAction): String = when (action) {
    is TriggerAction.QuickCommand -> {
        val label = QuickActions.byId[action.actionId]?.label ?: action.actionId
        if (action.runWithoutAsking) "$label (no ask)" else "offer $label"
    }
    TriggerAction.SpeakNotification -> "read it aloud"
    is TriggerAction.OfferPhoneTask -> "offer: ${action.goal}"
}

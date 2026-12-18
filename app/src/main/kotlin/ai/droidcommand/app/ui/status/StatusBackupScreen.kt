package ai.droidcommand.app.ui.status

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitle
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.settings.RemoteControlViewModel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * Plain-English status tray and local backup. Same data as Advanced → Remote Control,
 * brought forward so it is easier to find.
 */
@Composable
fun StatusBackupScreen(
    viewModel: RemoteControlViewModel = hiltViewModel(),
    settingsBackup: SettingsBackupViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsState()
    val settingsUi by settingsBackup.state.collectAsState()
    val now = System.currentTimeMillis()
    val rows = StatusTraySummary.rows(ui.statusTray, now)
    val saveSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> settingsBackup.writeExport(uri) }
    val restoreSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> settingsBackup.restoreFromUri(uri) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("status_backup_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Status and backup")
        Text(
            "Shows the latest health reports from your fleet apps on this phone. " +
                "Rows are kept across app restarts. Remote control stays off until you turn it on under Advanced.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SectionLabel("Fleet status")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(StatusTraySummary.overall(ui.statusTray, now), style = MaterialTheme.typography.titleMedium)
                DroidSecondaryButton(onClick = { viewModel.refresh() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Refresh status")
                }
                if (rows.isEmpty()) {
                    Text(
                        "No status reports yet. Pair a fleet app and open its status, or refresh after one checks in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    rows.forEach { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(row.node, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${row.headline} · ${row.freshness}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            row.details.forEach { detail ->
                                Text(detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        SectionLabel("Settings backup")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Save or restore this app's built-in feature switches. The file never includes keys, tokens, " +
                        "passwords, a Hugging Face token, or share-server keys. Restore replaces the current switches " +
                        "and turns every built-in feature off. Android's own backup is off for this app, so this is " +
                        "the copy you can keep. This is not the macros backup below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DroidPrimaryButton(
                    onClick = {
                        val name = settingsBackup.prepareExport()
                        if (name != null) saveSettings.launch(name)
                    },
                    enabled = !settingsUi.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_backup_save"),
                ) {
                    Text("Save settings backup")
                }
                DroidSecondaryButton(
                    onClick = { settingsBackup.requestRestore() },
                    enabled = !settingsUi.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_backup_restore"),
                ) {
                    Text("Restore settings backup")
                }
                settingsUi.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                settingsUi.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SectionLabel("Local backup")
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Export or restore this phone's saved macros, pairings, and status rows. Nothing is uploaded. API keys are not included. This does not restore the built-in feature switches above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DroidPrimaryButton(onClick = { viewModel.exportBackup() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Export local backup")
                }
                DroidSecondaryButton(onClick = { viewModel.importBackup() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Restore local backup")
                }
                ui.lastPreview?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    if (settingsUi.confirmRestore) {
        AlertDialog(
            onDismissRequest = { settingsBackup.cancelRestore() },
            title = { Text("Replace settings on this phone?") },
            text = {
                Text(
                    "This replaces the built-in feature switches on this phone with the file you pick. " +
                        "Every built-in feature will be switched off, including supervised phone control, " +
                        "Faster engine, quick offline commands, Model shelf, record and replay, custom assistants, " +
                        "and share on-phone model. Keys and tokens are not in that file and will not come back. " +
                        "Remote control stays off. Cancel leaves everything as it is.",
                )
            },
            confirmButton = {
                DroidTextButton(
                    onClick = { settingsBackup.cancelRestore() },
                    modifier = Modifier.testTag("settings_backup_restore_cancel"),
                ) { Text("Cancel") }
            },
            dismissButton = {
                DroidTextButton(
                    onClick = {
                        settingsBackup.cancelRestore()
                        restoreSettings.launch(arrayOf("text/plain", "*/*"))
                    },
                    modifier = Modifier.testTag("settings_backup_restore_confirm"),
                ) { Text("Pick file and restore") }
            },
        )
    }
}

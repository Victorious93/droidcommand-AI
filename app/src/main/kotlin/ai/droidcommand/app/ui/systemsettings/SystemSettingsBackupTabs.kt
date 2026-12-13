package ai.droidcommand.app.ui.systemsettings

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.systemsettings.BackupReason
import ai.droidcommand.systemsettings.SettingsTable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Victorious Framework · System Settings: the Backups tab.

/**
 * Whole-table JSON backups. One is saved by itself before the first change to a table in each app session; the owner can also save one any
 * time. Restoring a backup shows the same old-to-new preview as every other change and waits for the owner's confirmation.
 */
@Composable
internal fun BackupsTab(vm: SystemSettingsViewModel) {
    Text(
        "A backup is a copy of a whole table (System, Secure or Global), saved on this phone as JSON. One is saved by itself before the first change " +
            "to a table. Restoring shows every old and new value and waits for you. Entries added after the backup are left alone. " +
            "High-impact entries are never restored in bulk.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("ss_backups_note"),
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsTable.entries.forEach { t ->
            DroidSecondaryButton(onClick = { vm.backupNow(t) }, modifier = Modifier.testTag("ss_backup_now_${t.wire}")) {
                Text("Back up ${t.wire.replaceFirstChar { it.uppercase() }} now")
            }
        }
    }
    if (vm.backups.isEmpty()) {
        Text("No backups yet. One is saved before your first change.", modifier = Modifier.testTag("ss_backups_empty"))
        return
    }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }
    vm.backups.take(MAX_BACKUPS).forEach { b ->
        DroidCard(modifier = Modifier.testTag("ss_backup_${b.id.take(8)}")) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${b.table.replaceFirstChar { it.uppercase() }} table  ·  ${if (b.reason == BackupReason.AUTO) "saved automatically" else "saved by you"}", fontWeight = FontWeight.Medium)
                Text("${fmt.format(Date(b.createdAt))} · ${b.entries.size} entries · ${b.device}", style = MaterialTheme.typography.bodySmall)
                if (b.partial) {
                    Text("Some multi-line values could not be listed, so this copy may be incomplete.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                DroidPrimaryButton(onClick = { vm.previewBackupRestore(b) }, modifier = Modifier.testTag("ss_backup_restore_${b.id.take(8)}")) { Text("Preview restore") }
            }
        }
    }
    if (vm.backups.size > MAX_BACKUPS) Text("Showing the newest $MAX_BACKUPS backups.", style = MaterialTheme.typography.bodySmall)
}

private const val MAX_BACKUPS = 40

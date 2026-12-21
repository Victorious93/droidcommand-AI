package ai.droidcommand.app.ui.chat

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
internal fun RecoveryReview(
    options: List<RecoveryStep>,
    suggested: RecoveryStep?,
    busy: Boolean,
) {
    if (options.isEmpty()) {
        Text("No matching recovery steps. Missing readings cannot establish device health.")
        return
    }
    var selected by remember { mutableStateOf(suggested ?: options.first()) }
    var confirming by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    Text("Manual recovery plan", style = MaterialTheme.typography.titleMedium)
    Text("Confirm the reading in VictorRoot first. The report may be stale. Nothing runs automatically.")
    if (options.size > 1) {
        options.forEach { option ->
            TextButton(
                enabled = !busy && option != selected,
                onClick = {
                    selected = option
                    accepted = false
                },
            ) {
                Text(option.evidence + if (option == suggested) " · Model pick" else "")
            }
        }
    }
    Text(selected.evidence, style = MaterialTheme.typography.titleSmall)
    Text(selected.action)
    Text("Impact · ${selected.impact}")
    Text("Recovery · ${selected.recovery}")
    Text("Verify · ${selected.verify}")
    if (accepted) {
        Text("Accepted for manual follow-up. No action taken or result verified.")
        TextButton(onClick = { accepted = false }) { Text("Withdraw acceptance") }
    } else {
        Button(enabled = !busy, onClick = { confirming = true }) { Text("Review decision") }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Accept this manual step?") },
            text = { Text("${selected.evidence}\n\n${selected.action}\n\nThis choice lasts only on this screen and grants no device permissions.") },
            confirmButton = {
                TextButton(onClick = {
                    accepted = true
                    confirming = false
                }) { Text("Accept plan") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            },
        )
    }
}

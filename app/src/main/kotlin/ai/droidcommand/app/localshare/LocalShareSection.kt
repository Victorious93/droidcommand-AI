package ai.droidcommand.app.localshare

import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

private const val WARNING =
    "Other apps on this phone will be able to send text to the loaded on-phone model through a " +
        "local HTTP server on 127.0.0.1 only. They cannot run tools, change settings, send " +
        "messages, read files, or reach a cloud model. Each app still needs its own key. Continue?"

@Composable
fun LocalShareSection(viewModel: LocalShareViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }
    var confirmOn by remember { mutableStateOf(false) }
    var appName by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf("") }
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("advanced_local_share")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Share on-phone model with my apps", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Off until you turn it on. Serves the GGUF or LiteRT-LM file already loaded in Chat to other " +
                        "apps on this phone, on 127.0.0.1 only, text only. Not remote control.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.enabled,
                onCheckedChange = { on ->
                    if (on) confirmOn = true else viewModel.disable()
                },
                modifier = Modifier.testTag("advanced_local_share_switch"),
            )
        }
        if (state.running && state.baseUrl != null) {
            Text(
                "Listening at ${state.baseUrl}  (port ${state.port}). Stop from the notification or this switch.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("advanced_local_share_url"),
            )
        }
        state.error?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                label = { Text("Port (blank = random)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f).testTag("advanced_local_share_port"),
                singleLine = true,
            )
            DroidTextButton(
                onClick = {
                    val parsed = portText.toIntOrNull() ?: 0
                    viewModel.setPort(parsed)
                },
            ) { Text("Save port") }
        }
        Text("Per-app keys", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Each app gets its own bearer token. Shown once. Stored as a hash. Never put in backups.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = appName,
            onValueChange = { appName = it },
            label = { Text("App name") },
            modifier = Modifier.fillMaxWidth().testTag("advanced_local_share_token_name"),
            singleLine = true,
        )
        DroidPrimaryButton(
            onClick = {
                if (appName.isNotBlank()) {
                    viewModel.createToken(appName)
                    appName = ""
                }
            },
            modifier = Modifier.testTag("advanced_local_share_create_token"),
            enabled = appName.isNotBlank(),
        ) { Text("Create key") }
        state.tokens.forEach { token ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(token.appName, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                DroidTextButton(onClick = { viewModel.revokeToken(token.id) }) { Text("Revoke") }
            }
        }
        if (state.receipts.isNotEmpty()) {
            Text("Recent use (app, time, token counts — never the prompt)", style = MaterialTheme.typography.bodySmall)
            state.receipts.take(5).forEach { receipt ->
                Text(
                    "${receipt.appName}  ${receipt.status}  in=${receipt.promptTokens} out=${receipt.completionTokens}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmOn) {
        AlertDialog(
            onDismissRequest = { confirmOn = false },
            title = { Text("Share the on-phone model?") },
            text = { Text(WARNING) },
            confirmButton = {
                DroidPrimaryButton(
                    onClick = {
                        confirmOn = false
                        viewModel.confirmEnable()
                    },
                    modifier = Modifier.testTag("advanced_local_share_confirm"),
                ) { Text("Turn on") }
            },
            dismissButton = {
                DroidTextButton(onClick = { confirmOn = false }) { Text("Cancel") }
            },
        )
    }

    val created = state.lastCreated
    if (created != null) {
        AlertDialog(
            onDismissRequest = { viewModel.clearLastCreated() },
            title = { Text("Copy this key now") },
            text = {
                Text(
                    "For ${created.record.appName}. It will not be shown again.\n\n${created.plaintext}",
                    modifier = Modifier.testTag("advanced_local_share_plaintext"),
                )
            },
            confirmButton = {
                DroidPrimaryButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("on-phone model key", created.plaintext))
                        viewModel.clearLastCreated()
                    },
                ) { Text("Copy and close") }
            },
            dismissButton = {
                DroidTextButton(onClick = { viewModel.clearLastCreated() }) { Text("Close") }
            },
        )
    }
}

package ai.droidcommand.app.quickcommands

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.quickcommands.QuickActions
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

@Composable
fun QuickCommandBar(viewModel: QuickCommandViewModel) {
    val state by viewModel.state.collectAsState()
    if (!state.enabled) return
    val context = LocalContext.current
    val flashlightIds = setOf(QuickActions.FLASHLIGHT_ON.id, QuickActions.FLASHLIGHT_OFF.id)
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.confirm() else viewModel.onCameraDenied()
    }
    DroidCard(modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("quick_offline_command_bar")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quick command", style = MaterialTheme.typography.titleSmall)
            Text(
                "Runs on this phone, offline. Nothing happens until you tap Do it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.pending != null) {
                Text(state.notice.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                if (state.showSkipOption) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = state.skipChecked,
                            onCheckedChange = viewModel::setSkipChecked,
                            modifier = Modifier.testTag("quick_offline_command_skip"),
                        )
                        Text(
                            "Don't ask again for this harmless action",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DroidPrimaryButton(
                        onClick = {
                            val needsCamera = state.pending?.action?.id in flashlightIds
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                PackageManager.PERMISSION_GRANTED
                            if (needsCamera && !granted) {
                                cameraPermission.launch(Manifest.permission.CAMERA)
                            } else {
                                viewModel.confirm()
                            }
                        },
                        enabled = !state.busy,
                        modifier = Modifier.testTag("quick_offline_command_do"),
                    ) { Text("Do it") }
                    DroidTextButton(
                        onClick = viewModel::deny,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("quick_offline_command_dont"),
                    ) { Text("Don't") }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.draft,
                        onValueChange = viewModel::onDraftChange,
                        modifier = Modifier.weight(1f).testTag("quick_offline_command_input"),
                        shape = RoundedCornerShape(16.dp),
                        maxLines = 2,
                        enabled = !state.busy,
                        placeholder = {
                            Text(
                                "turn on the flashlight",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                    DroidSecondaryButton(
                        onClick = viewModel::submit,
                        enabled = !state.busy && state.draft.isNotBlank(),
                        modifier = Modifier.testTag("quick_offline_command_go"),
                    ) { Text("Go") }
                }
                state.notice?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

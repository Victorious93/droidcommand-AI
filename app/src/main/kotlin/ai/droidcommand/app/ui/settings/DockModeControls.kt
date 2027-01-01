package ai.droidcommand.app.ui.settings

import ai.droidcommand.app.supervised.agent.PhoneAgentHostEntryPoint
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dagger.hilt.android.EntryPointAccessors

/** The dock computer's key, shown under the Dock mode switch while it is on. */
@Composable
fun DockModeControls() {
    val context = LocalContext.current
    val host = remember { EntryPointAccessors.fromApplication(context.applicationContext, PhoneAgentHostEntryPoint::class.java).phoneAgentHost() }
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("advanced_dock_controls")) {
        Text(
            "Give this phone's dock key to your dock computer once. It works only over the USB cable.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DroidSecondaryButton(
                onClick = {
                    copySensitive(context, host.dockKey())
                    message = "Dock key copied. Paste it on the dock computer, then clear your clipboard."
                },
                modifier = Modifier.testTag("advanced_dock_copy_key"),
            ) { Text("Copy dock key") }
            DroidTextButton(
                onClick = {
                    host.newDockKey()
                    message = "New key made. The old one no longer works."
                },
                modifier = Modifier.testTag("advanced_dock_new_key"),
            ) { Text("New key") }
        }
        (message ?: host.lastError)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun copySensitive(context: Context, secret: String) {
    val clip = ClipData.newPlainText("Dock key", secret)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

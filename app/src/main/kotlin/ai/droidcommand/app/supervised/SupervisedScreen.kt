package ai.droidcommand.app.supervised

import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.ScreenTitleWithHelp
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidDangerButton
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ux.ScreenHelpCatalog
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@Composable
fun SupervisedScreen(viewModel: SupervisedViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity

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
                "On. Type a goal. The AI looks at this phone's screen and proposes one tap, type, scroll, Back, Home, or open-app step. You approve each step. There is no auto-run."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (ui.status.isNotBlank()) {
            Text(ui.status, style = MaterialTheme.typography.bodySmall)
        }

        if (ui.enabled && ui.available) {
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
            enabled = ui.running || ui.pending != null,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("supervised_stop"),
        ) { Text("Stop") }

        ui.pending?.let { pending ->
            DroidCard(modifier = Modifier.testTag("supervised_approval_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Approve this step?", style = MaterialTheme.typography.titleMedium)
                    Text("Step ${pending.index} of 25", style = MaterialTheme.typography.bodySmall)
                    Text(pending.action.summary(), style = MaterialTheme.typography.bodyMedium)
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

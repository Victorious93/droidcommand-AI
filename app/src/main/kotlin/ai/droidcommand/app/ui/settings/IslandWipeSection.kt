package ai.droidcommand.app.ui.settings

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.text.DateFormat
import java.util.Date

/**
 * Control panel for VictorLaunch's Island inactivity wipe. VictorLaunch does the counting and the erasing, and asks
 * Allow on its own screen for every change; this card only shows the state, sends the request and keeps a log.
 */
@Composable
fun IslandWipeSection(viewModel: IslandWipeViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsState()
    val s = ui.state
    SectionLabel("Island inactivity wipe (optional)")

    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Note(
                "Off by default. When on, VictorLaunch erases its Island work profile if this phone isn't unlocked for the " +
                    "time you set. The time keeps counting while the phone is off. Your personal apps and VictorLaunch stay. " +
                    "VictorLaunch asks Allow on its own screen before any change.",
            )
            when {
                s == null -> Note("Not read yet. Tap Refresh.")
                !s.available -> Unit
                s.enabled -> {
                    val left = s.remainingMinutes?.let { m -> " About ${m / 60} h ${m % 60} min left." }.orEmpty()
                    Text(
                        "On: erases Island after ${s.timeoutHours} hours without an unlock.$left",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("island_wipe_status"),
                    )
                    if (s.wipePending) Note("VictorLaunch has asked Island to erase and is waiting for it to finish.")
                }
                else -> Text("Off.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("island_wipe_status"))
            }
            s?.problems()?.forEach { Note(it) }
            OutlinedTextField(
                value = ui.hoursText,
                onValueChange = viewModel::onHoursChanged,
                label = { Text("Hours without an unlock (2 to 720)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.testTag("island_wipe_hours"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(onClick = viewModel::turnOn, enabled = !ui.busy, modifier = Modifier.testTag("island_wipe_on")) {
                    Text(if (s?.enabled == true) "Change time" else "Turn on")
                }
                DroidSecondaryButton(onClick = viewModel::turnOff, enabled = !ui.busy && s?.enabled == true) { Text("Turn off") }
                DroidSecondaryButton(onClick = viewModel::refresh, enabled = !ui.busy) { Text("Refresh") }
            }
            ui.note?.let { Note(it) }
        }
    }

    SectionLabel("Island remote wipe (optional)")
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Note(
                "Off by default. When on, your paired VictorLinux coordinator can erase Island if you lose this phone: " +
                    "`victor-fleet wipe island`. DroidCommand checks the coordinator's signature and that the wipe names this " +
                    "phone, then VictorLaunch erases Island without asking, because a lost phone can't answer. Only Island is " +
                    "erased. Turning it on or off asks Allow on VictorLaunch's screen. It needs the fleet worker paired and on.",
            )
            when {
                s == null -> Note("Not read yet. Tap Refresh above.")
                !s.available -> Unit
                else -> Text(
                    if (s.remoteWipeEnabled) "On: the coordinator can erase Island." else "Off.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("island_remote_wipe_status"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(
                    onClick = viewModel::remoteWipeOn,
                    enabled = !ui.busy && s != null && s.available && !s.remoteWipeEnabled,
                    modifier = Modifier.testTag("island_remote_wipe_on"),
                ) { Text("Turn on") }
                DroidSecondaryButton(onClick = viewModel::remoteWipeOff, enabled = !ui.busy && s?.remoteWipeEnabled == true) { Text("Turn off") }
            }
        }
    }

    SectionLabel("Whole-phone wipe, rooted phones only (optional)")
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Note(
                "Off by default. When on, a remote wipe sent with `victor-fleet wipe phone` factory-resets this whole phone " +
                    "through root, erasing everything on it, personal apps and files included. This can't be undone. With " +
                    "the timer option, the inactivity wipe resets the phone too instead of erasing only Island. It needs " +
                    "Allow root in VictorLaunch's Dev panel, and VictorLaunch asks Allow before any change. If root fails, " +
                    "Island is erased instead.",
            )
            when {
                s == null -> Note("Not read yet. Tap Refresh above.")
                !s.available -> Unit
                else -> Text(
                    when {
                        !s.phoneWipeEnabled -> "Off."
                        s.phoneWipeOnTimer -> "On: remote wipes and the inactivity timer reset the whole phone."
                        else -> "On: remote wipes reset the whole phone. The timer still erases only Island."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("phone_wipe_status"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroidPrimaryButton(
                    onClick = { viewModel.phoneWipeOn(timer = false) },
                    enabled = !ui.busy && s != null && s.available && (!s.phoneWipeEnabled || s.phoneWipeOnTimer),
                    modifier = Modifier.testTag("phone_wipe_on"),
                ) { Text("Turn on") }
                DroidSecondaryButton(
                    onClick = { viewModel.phoneWipeOn(timer = true) },
                    enabled = !ui.busy && s != null && s.available && !s.phoneWipeOnTimer,
                ) { Text("On, with timer") }
                DroidSecondaryButton(onClick = viewModel::phoneWipeOff, enabled = !ui.busy && s?.phoneWipeEnabled == true) { Text("Turn off") }
            }
        }
    }

    if (ui.log.isNotEmpty()) {
        DroidCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Requests sent from this phone", style = MaterialTheme.typography.titleMedium)
                val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                ui.log.take(10).forEach { e -> Note("${fmt.format(Date(e.atMs))}: ${e.action}, ${e.outcome}") }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

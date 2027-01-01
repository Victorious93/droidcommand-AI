package ai.droidcommand.app.ui.chat

import ai.droidcommand.app.fleet.ControllerNodeSignature
import ai.droidcommand.security.KnownFleet
import ai.droidcommand.security.NodeSignatureDecision
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

internal enum class MusicAction(val label: String) {
    PLAY("Play"),
    PAUSE("Pause"),
    PREVIOUS("Previous"),
    NEXT("Next"),
}

internal fun musicAction(text: String): MusicAction? =
    when (text.trim().trimEnd('.', '!', '?').lowercase()) {
        "play music", "resume music", "resume playback" -> MusicAction.PLAY
        "pause music", "pause playback" -> MusicAction.PAUSE
        "next song", "next track", "skip song", "skip track" -> MusicAction.NEXT
        "previous song", "previous track" -> MusicAction.PREVIOUS
        else -> null
    }

/** Only a tap can send a fixed action. No prompt, title, model output or caller extras are forwarded. */
@Composable
internal fun PanelMusic(enabled: Boolean, suggested: MusicAction?, beforeLaunch: () -> Unit) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val control = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        status = when (result.resultCode) {
            Activity.RESULT_OK -> "Command accepted by VictorLaunch."
            Activity.RESULT_FIRST_USER -> "Choose songs in VictorLaunch → Widgets → Music first."
            Activity.RESULT_FIRST_USER + 1 -> "No next track in the queue."
            else -> "Check the DroidCommand assistant add-on in VictorLaunch."
        }
    }

    fun send(action: MusicAction) {
        beforeLaunch()
        val target = KnownFleet.VICTOR_LAUNCH.androidPackages.single()
        if (ControllerNodeSignature(context).beforeBindOrCommand(target) !is NodeSignatureDecision.Allowed) {
            status = "Install a verified VictorLaunch build to control music."
            return
        }
        try {
            control.launch(Intent("com.victorious.launch.music.${action.name}").setPackage(target))
        } catch (_: android.content.ActivityNotFoundException) {
            status = "Update VictorLaunch to use music controls."
        } catch (_: SecurityException) {
            status = "Android blocked the music control."
        }
    }

    Column {
        Row {
            TextButton(onClick = {
                expanded = !expanded
                status = ""
            }) { Text(if (expanded) "Hide controls" else "Music") }
            if (suggested != null) {
                TextButton(enabled = enabled, onClick = { send(suggested) }) { Text("${suggested.label} in VictorLaunch") }
            }
        }
        if (expanded) {
            Row {
                for (action in listOf(MusicAction.PLAY, MusicAction.PAUSE)) {
                    TextButton(enabled = enabled, onClick = { send(action) }) { Text(action.label) }
                }
            }
            Row {
                for (action in listOf(MusicAction.PREVIOUS, MusicAction.NEXT)) {
                    TextButton(enabled = enabled, onClick = { send(action) }) { Text(action.label) }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

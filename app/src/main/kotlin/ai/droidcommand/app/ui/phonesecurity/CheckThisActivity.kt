package ai.droidcommand.app.ui.phonesecurity

import ai.droidcommand.app.ui.components.DroidGroup
import ai.droidcommand.app.ui.components.DroidNote
import ai.droidcommand.app.ui.components.DroidRowDivider
import ai.droidcommand.app.ui.components.ScreenTitle
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidCommandTheme
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint

/**
 * The share-menu "Check this" target for one link, Android app, PDF or picture. Shows on-phone checks, then a
 * VirusTotal lookup when the owner has saved a key. A whole file is uploaded only on the Upload tap. Not run on a
 * device.
 */
@AndroidEntryPoint
class CheckThisActivity : ComponentActivity() {
    private val viewModel: CheckThisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        viewModel.start(intent)
        setIntent(Intent())
        setContent {
            DroidCommandTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val ui by viewModel.state.collectAsState()
                    Column(
                        modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("check_this"),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ScreenTitle("Check this")
                        ui.subject?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        when {
                            ui.reading -> Text("Reading it on this phone…")
                            ui.problem != null -> Text(ui.problem.orEmpty())
                            else -> {
                                SectionLabel("On this phone")
                                DroidGroup {
                                    ui.local.forEachIndexed { i, f ->
                                        if (i > 0) DroidRowDivider()
                                        FindingRow(f)
                                    }
                                }
                                SectionLabel("VirusTotal")
                                VirusTotalPart(ui, isLink = ui.isLink, onSend = viewModel::uploadOrScan)
                            }
                        }
                        DroidNote(
                            "These checks flag tricks and known-bad items. They can't promise something is safe.",
                            icon = Icons.Filled.Shield,
                        )
                        DroidSecondaryButton(onClick = { finish() }, modifier = Modifier.testTag("check_this_close")) { Text("Close") }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(Intent())
    }
}

@Composable
private fun VirusTotalPart(ui: CheckThisUi, isLink: Boolean, onSend: () -> Unit) {
    when (ui.vtStep) {
        VtStep.NO_KEY -> DroidNote("Add your VirusTotal key in Advanced, Phone security to look this up. Nothing was sent.")
        VtStep.LOOKING -> Text("Asking VirusTotal…")
        VtStep.SENDING -> Text(if (isLink) "Asking VirusTotal to scan the link…" else "Uploading to VirusTotal…")
        VtStep.WAITING -> Text("VirusTotal is scanning. This can take a minute or two.")
        VtStep.DONE, VtStep.NOT_SEEN -> ui.vt?.let { DroidGroup { FindingRow(it) } }
    }
    ui.sentNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (ui.vtStep == VtStep.NOT_SEEN) {
        Text(
            if (isLink) {
                "VirusTotal can visit the link and scan the page."
            } else {
                "Upload sends the whole file to VirusTotal, where security researchers can download it. Don't upload private documents or photos."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        DroidPrimaryButton(onClick = onSend, modifier = Modifier.testTag("check_this_send")) {
            Text(if (isLink) "Scan link on VirusTotal" else "Upload to VirusTotal")
        }
    }
}

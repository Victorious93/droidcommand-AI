package ai.droidcommand.app.ui.phonesecurity

import ai.droidcommand.app.phonesecurity.AndroidPhoneHealthFacts
import ai.droidcommand.app.phonesecurity.AndroidPhoneSecurityFacts
import ai.droidcommand.app.phonesecurity.FleetSecurityRows
import ai.droidcommand.app.ui.components.DroidGroup
import ai.droidcommand.app.ui.components.DroidNote
import ai.droidcommand.app.ui.components.DroidRowDivider
import ai.droidcommand.app.ui.components.PillTone
import ai.droidcommand.app.ui.components.ScreenTitle
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.components.pillColors
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.security.CheckResult
import ai.droidcommand.security.PhoneHealthReview
import ai.droidcommand.security.PhoneSecurityFinding
import ai.droidcommand.security.PhoneSecurityReview
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.time.LocalDate

/**
 * Phone security: a read-only look at this phone's own security settings (phase 1) and its battery, storage, root and
 * Island status (phase 2). It reads, it never changes a setting, and it asks for no new permission. "Check again"
 * re-reads, because the owner changes these in Android's Settings, outside this app. Root and Island are checked only
 * on a tap, because each asks another app (VictorSuite asks Allow first; VictorLaunch answers a read-only status).
 */
@Composable
fun PhoneSecurityScreen(viewModel: PhoneSecurityViewModel = hiltViewModel()) {
    val context = LocalContext.current
    var checks by rememberSaveable { mutableIntStateOf(0) }
    val findings = remember(checks) {
        PhoneSecurityReview.review(AndroidPhoneSecurityFacts.read(context.applicationContext), LocalDate.now())
    }
    val health = remember(checks) { PhoneHealthReview.review(AndroidPhoneHealthFacts.read(context.applicationContext)) }
    val ui by viewModel.state.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("phone_security"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Phone security")
        DroidNote(
            "This page only reads and changes nothing. Apps, root and Island are checked only when you tap; root and Island go through VictorSuite and VictorLaunch.",
            icon = Icons.Filled.Shield,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            SectionLabel("This phone", modifier = Modifier.weight(1f))
            DroidTextButton(onClick = { checks++ }, modifier = Modifier.testTag("phone_security_recheck")) { Text("Check again") }
        }
        DroidGroup {
            findings.forEachIndexed { i, f ->
                if (i > 0) DroidRowDivider()
                FindingRow(f)
            }
        }
        SectionLabel("Battery and storage")
        DroidGroup {
            health.forEachIndexed { i, f ->
                if (i > 0) DroidRowDivider()
                FindingRow(f)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            SectionLabel("Apps", modifier = Modifier.weight(1f))
            DroidTextButton(onClick = viewModel::checkApps, enabled = !ui.appsBusy, modifier = Modifier.testTag("phone_security_check_apps")) {
                Text(if (ui.appsBusy) "Checking…" else "Check apps")
            }
        }
        val apps = ui.apps
        if (apps == null) {
            DroidNote("Check apps lists the apps on this phone and the powers they hold. The list stays on this phone.")
        } else {
            DroidGroup {
                apps.forEachIndexed { i, f ->
                    if (i > 0) DroidRowDivider()
                    FindingRow(f)
                }
            }
        }
        SectionLabel("Root and Island")
        DroidGroup {
            FindingRow(FleetSecurityRows.root(ui.root))
            Row(modifier = Modifier.fillMaxWidth().padding(start = 54.dp, bottom = 8.dp)) {
                DroidTextButton(onClick = viewModel::checkRoot, enabled = !ui.rootBusy, modifier = Modifier.testTag("phone_security_check_root")) {
                    Text(if (ui.rootBusy) "Waiting for VictorSuite…" else "Check root")
                }
            }
            DroidRowDivider()
            FindingRow(FleetSecurityRows.island(ui.island, ui.islandProblem))
            Row(modifier = Modifier.fillMaxWidth().padding(start = 54.dp, bottom = 8.dp)) {
                DroidTextButton(onClick = viewModel::checkIsland, enabled = !ui.islandBusy, modifier = Modifier.testTag("phone_security_check_island")) {
                    Text(if (ui.islandBusy) "Asking VictorLaunch…" else "Check Island")
                }
            }
        }
    }
}

private fun CheckResult.tone(): PillTone = when (this) {
    CheckResult.GOOD -> PillTone.Success
    CheckResult.ATTENTION -> PillTone.Warning
    CheckResult.RISK -> PillTone.Error
    CheckResult.INFO, CheckResult.UNKNOWN -> PillTone.Neutral
}

@Composable
private fun FindingRow(f: PhoneSecurityFinding) {
    val tint = pillColors(f.result.tone()).second
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag("phone_security_${f.id}"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = when (f.result) {
                CheckResult.GOOD -> Icons.Filled.CheckCircle
                CheckResult.ATTENTION -> Icons.Filled.Warning
                CheckResult.RISK -> Icons.Filled.Error
                CheckResult.INFO -> Icons.Filled.Info
                CheckResult.UNKNOWN -> Icons.AutoMirrored.Filled.HelpOutline
            },
            contentDescription = when (f.result) {
                CheckResult.GOOD -> "Good"
                CheckResult.ATTENTION -> "Needs attention"
                CheckResult.RISK -> "Risk"
                CheckResult.INFO -> "Information"
                CheckResult.UNKNOWN -> "Couldn't check"
            },
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.title, style = MaterialTheme.typography.bodyLarge)
            Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

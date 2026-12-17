package ai.droidcommand.app.ui.settings

import ai.droidcommand.app.supervised.agent.PhoneAgentHostEntryPoint
import ai.droidcommand.app.termux.AndroidPendingIntentRunCommandClient
import ai.droidcommand.app.termux.ForegroundSessionLauncher
import ai.droidcommand.app.ui.components.DroidGroup
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.termux.ForegroundSessionRequest
import ai.droidcommand.termux.PhoneControlForAgents
import ai.droidcommand.termux.RunCommandContract
import ai.droidcommand.termux.SubscriptionCodingAgent
import ai.droidcommand.termux.SubscriptionCodingAgentScripts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dagger.hilt.android.EntryPointAccessors

/**
 * "Use a plan you already pay for": opens the vendor's own Claude Code or Codex CLI in a visible VictorSuite terminal.
 * The owner signs in there and accepts that vendor's terms there; this app never sees the login. Chat itself stays
 * API-key only. Every launch first shows the exact script and waits for the owner's Run tap.
 */
@Composable
fun SubscriptionAgentsSection() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val installed = remember(refresh) { AndroidPendingIntentRunCommandClient.isVictorSuiteInstalled(context) }
    val permitted = remember(refresh) { AndroidPendingIntentRunCommandClient.hasRunCommandPermission(context) }
    var pending by remember { mutableStateOf<ForegroundSessionRequest?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val phoneAgent = remember { EntryPointAccessors.fromApplication(context.applicationContext, PhoneAgentHostEntryPoint::class.java).phoneAgentHost() }
    val phoneControlOn = remember(refresh) { phoneAgent.enabled() }

    SectionLabel("Use a plan you already pay for")
    Text(
        "Run Claude Code or Codex in VictorSuite and sign in there with your Claude or ChatGPT plan instead of an API key. " +
            "You sign in inside the official app and accept its terms there; DroidCommand never sees the login. " +
            "Chat on this phone still uses the keys above.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    DroidGroup {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !installed -> Text(
                    "VictorSuite (or Termux) is not installed on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                )
                !permitted -> {
                    Text(
                        "DroidCommand needs permission to start commands in VictorSuite. In VictorSuite, " +
                            "allow-external-apps=true must also be set in ~/.termux/termux.properties.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    DroidPrimaryButton(
                        onClick = { askPermission.launch(RunCommandContract.target().permission) },
                        modifier = Modifier.testTag("subscription_agents_permission"),
                    ) { Text("Allow") }
                }
                else -> Text(
                    "Ready. Each button shows the exact command before anything runs.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        SubscriptionCodingAgent.entries.forEach { agent ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(agent.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Signs in with ${agent.signInPlans}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DroidSecondaryButton(
                        onClick = { pending = SubscriptionCodingAgentScripts.installRequest(agent) },
                        enabled = installed && permitted,
                        modifier = Modifier.testTag("subscription_agent_install_${agent.name}"),
                    ) { Text("Install") }
                    DroidPrimaryButton(
                        onClick = { pending = SubscriptionCodingAgentScripts.openRequest(agent) },
                        enabled = installed && permitted,
                        modifier = Modifier.testTag("subscription_agent_open_${agent.name}"),
                    ) { Text("Open") }
                }
                if (agent == SubscriptionCodingAgent.CLAUDE_CODE) {
                    Text(
                        if (phoneControlOn) {
                            "Phone control: Claude Code can read this screen and propose steps after you allow it here, step by step."
                        } else {
                            "Phone control is off. Turn on Supervised phone control and Phone control for coding agents under " +
                                "Built-in features to let Claude Code use this phone's screen."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    phoneAgent.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    DroidSecondaryButton(
                        onClick = { pending = PhoneControlForAgents.connectRequest(phoneAgent.url(), phoneAgent.token()) },
                        enabled = installed && permitted && phoneControlOn,
                        modifier = Modifier.testTag("subscription_agent_phone_control"),
                    ) { Text("Connect phone control") }
                }
            }
        }
    }

    pending?.let { request ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(request.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("VictorSuite will open and run this in a terminal you can see:", style = MaterialTheme.typography.bodySmall)
                    Text(request.shownScript, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                DroidPrimaryButton(onClick = {
                    pending = null
                    message = when (val outcome = ForegroundSessionLauncher.launch(context, request)) {
                        ForegroundSessionLauncher.Outcome.Started -> null
                        is ForegroundSessionLauncher.Outcome.Failed -> outcome.reason
                    }
                    refresh++
                }) { Text("Run") }
            },
            dismissButton = { DroidTextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

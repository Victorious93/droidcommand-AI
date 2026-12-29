package ai.droidcommand.app.ui.models

import ai.droidcommand.app.ui.components.DroidGroup
import ai.droidcommand.app.ui.components.DroidNote
import ai.droidcommand.app.ui.components.DroidSwitchRow
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import ai.droidcommand.llm.local.broker.AdvancedModelSettings
import ai.droidcommand.llm.local.broker.AutoReplyMode
import ai.droidcommand.llm.local.broker.PcOffloadMode
import ai.droidcommand.llm.local.broker.PhoneRamClass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Plain-English lines for the Models, then Advanced panel. Pure, so JVM tests can check the wording. */
object AdvancedModelSettingsText {
    fun lines(s: AdvancedModelSettings): List<String> = listOf(
        "VictorSMS priority lock: " + if (s.smsPriorityLock) "On" else "Off",
        "Interrupt allow-list: " + if (s.interruptAllowList.isEmpty()) "Empty" else s.interruptAllowList.sorted().joinToString(", "),
        "RAM budget: " + s.ramBudgetMb4Gb + " MB on 4 GB phones, " + s.ramBudgetMb3Gb + " MB on 3 GB phones",
        "Headroom kept free: " + s.headroomPercent + "% (usable " + s.usableRamMb(PhoneRamClass.PHONE_4GB) +
            " MB on 4 GB, " + s.usableRamMb(PhoneRamClass.PHONE_3GB) + " MB on 3 GB)",
        "Heavy models at once: at most " + s.maxHeavyModels,
        "Unload idle model after: " + s.idleUnloadSeconds + " s",
        "Thermal back-off: " + if (s.thermalBackoff) "On" else "Off",
        "PC offload: " + when (s.pcOffload) {
            PcOffloadMode.OFF_UNTIL_PAIRED_THEN_BIG_JOBS -> "Off until a PC is paired, then big jobs only"
            PcOffloadMode.OFF -> "Off"
        },
        "Text replies: " + when (s.autoReply) {
            AutoReplyMode.DRAFT_FOR_APPROVAL -> "Draft for approval, never auto-sent"
            AutoReplyMode.TEMPLATE_ONLY -> "Saved template only"
        },
        "Deadlines: Hard " + s.hardDeadlineSeconds / 60 + " min, Soon " + s.soonDeadlineSeconds / 60 +
            " min, Can wait " + s.canWaitDeadlineSeconds / 3600 + " h, Scheduled",
        "Shared base model: " + (s.baseModel?.id ?: "Not picked yet (Qwen3 0.6B or 0.8B, chosen by a phone test)"),
    )
}

/**
 * Models, then Advanced. Shows the broker settings with safe defaults and lets the priority lock and
 * thermal back-off be switched, plus a reset to defaults. Changes stay on this screen for now; the
 * broker is not connected to real model runs yet.
 */
@Composable
fun AdvancedModelsPanel(onBack: () -> Unit) {
    val defaults = AdvancedModelSettings.defaults()
    var smsLock by rememberSaveable { mutableStateOf(defaults.smsPriorityLock) }
    var thermal by rememberSaveable { mutableStateOf(defaults.thermalBackoff) }
    val shown = defaults.copy(smsPriorityLock = smsLock, thermalBackoff = thermal)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("models_advanced"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DroidTextButton(onClick = onBack) { Text("Back to Models") }
        Text("Advanced", style = MaterialTheme.typography.headlineSmall)
        DroidNote("Settings for small task models on this phone. VictorSMS always comes first. Nothing here sends a text.")
        DroidGroup {
            DroidSwitchRow(
                title = "VictorSMS priority lock",
                subtitle = "Waiting text jobs run before other jobs",
                checked = smsLock,
                onCheckedChange = { smsLock = it },
                modifier = Modifier.padding(horizontal = 16.dp).testTag("advanced_sms_lock"),
            )
            DroidSwitchRow(
                title = "Thermal back-off",
                subtitle = "Slow down or hold heavy jobs when the phone is hot",
                checked = thermal,
                onCheckedChange = { thermal = it },
                modifier = Modifier.padding(horizontal = 16.dp).testTag("advanced_thermal"),
            )
        }
        SectionLabel("Current values")
        AdvancedModelSettingsText.lines(shown).forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        DroidSecondaryButton(
            onClick = {
                val d = shown.reset()
                smsLock = d.smsPriorityLock
                thermal = d.thermalBackoff
            },
            modifier = Modifier.testTag("advanced_reset"),
        ) { Text("Reset to defaults") }
        DroidNote("Preview only. These choices are not saved yet and do not change how models run.")
    }
}

package ai.droidcommand.app.ui.chat

import ai.droidcommand.app.ui.theme.DroidPrimaryButton
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.generatedui.AnswerCard
import ai.droidcommand.generatedui.AnswerCardDispatch
import ai.droidcommand.generatedui.AnswerCardPresentation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Renders a parsed answer card. Tapping a choice or submitting the form only calls
 * [onReply] with ordinary chat text. Nothing here runs a tool, opens a URL, or
 * confirms an approval.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnswerCardBlock(
    presentation: AnswerCardPresentation.Card,
    interactive: Boolean,
    onReply: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("answer_card")) {
        if (presentation.surroundingText.isNotBlank()) {
            Text(presentation.surroundingText, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(presentation.card.prompt, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        when (val card = presentation.card) {
            is AnswerCard.Choice -> ChoiceButtons(card, interactive, onReply)
            is AnswerCard.YesNo -> YesNoButtons(interactive, onReply)
            is AnswerCard.Form -> FormFields(card, interactive, onReply)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceButtons(card: AnswerCard.Choice, interactive: Boolean, onReply: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        card.options.forEach { option ->
            DroidSecondaryButton(
                onClick = {
                    val text = AnswerCardDispatch.choice(card, option.id) ?: return@DroidSecondaryButton
                    onReply(text)
                },
                enabled = interactive,
                modifier = Modifier.testTag("answer_card_option_${option.id}"),
            ) {
                Text(option.label)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YesNoButtons(interactive: Boolean, onReply: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DroidSecondaryButton(
            onClick = { onReply(AnswerCardDispatch.yesNo(true)) },
            enabled = interactive,
            modifier = Modifier.testTag("answer_card_yes"),
        ) { Text("Yes") }
        DroidSecondaryButton(
            onClick = { onReply(AnswerCardDispatch.yesNo(false)) },
            enabled = interactive,
            modifier = Modifier.testTag("answer_card_no"),
        ) { Text("No") }
    }
}

@Composable
private fun FormFields(card: AnswerCard.Form, interactive: Boolean, onReply: (String) -> Unit) {
    var values by remember(card) { mutableStateOf(card.fields.associate { it.id to "" }) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        card.fields.forEach { field ->
            OutlinedTextField(
                value = values[field.id].orEmpty(),
                onValueChange = { if (interactive) values = values + (field.id to it) },
                enabled = interactive,
                label = { Text(field.label) },
                placeholder = field.hint?.let { hint -> { Text(hint) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("answer_card_field_${field.id}"),
            )
        }
        DroidPrimaryButton(
            onClick = {
                val text = AnswerCardDispatch.form(card, values) ?: return@DroidPrimaryButton
                onReply(text)
            },
            enabled = interactive && card.fields.all { values[it.id].orEmpty().isNotBlank() },
            modifier = Modifier.testTag("answer_card_submit"),
        ) { Text("Send") }
    }
}

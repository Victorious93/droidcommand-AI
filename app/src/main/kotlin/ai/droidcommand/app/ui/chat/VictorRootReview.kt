package ai.droidcommand.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VictorRootReview(state: ChatUiState, viewModel: ChatViewModel) {
    val selected = state.localModels.firstOrNull { it.id == state.activeLocalModelId && state.activePcHost == null }
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Explain a VictorRoot report") }
    if (!open) return
    var text by remember { mutableStateOf("") }
    var response by remember(selected?.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val request = remember(text) { diagnosticRequest(text) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("VictorRoot · Local explanation") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Paste a report from VictorRoot. Only the five categories below go to the selected GGUF model. No tools, chat history or cloud fallback.")
                if (selected == null) {
                    Text("Close this window and select an imported on-device GGUF model in Chat.")
                } else {
                    Text("On device · ${selected.label}")
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(2049); response = "" },
                    enabled = !busy,
                    label = { Text("VictorRoot report") },
                    maxLines = 4,
                )
                if (request != null) {
                    Text(request.messages.single().content)
                } else if (text.isNotBlank()) {
                    Text("Paste the complete original report. Unsupported or incomplete format.")
                }
                if (response.isNotEmpty()) Text(response)
                if (busy) Text("Generating locally. Closing discards the answer. Processing may continue.")
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        confirmButton = {
            TextButton(
                enabled = !busy && !state.sending && selected != null && request != null,
                onClick = {
                    if (selected != null && !busy) {
                        busy = true
                        response = ""
                        scope.launch {
                            try {
                                response = viewModel.explainVictorRoot(selected.id, text)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                response = "Local inference failed. Check the model and available memory."
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            ) { Text("Explain locally") }
        },
    )
}

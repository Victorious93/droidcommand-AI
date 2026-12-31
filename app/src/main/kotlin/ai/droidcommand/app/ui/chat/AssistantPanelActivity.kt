package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.shortcuts.QuickAction
import ai.droidcommand.app.ui.components.rememberDraft
import ai.droidcommand.app.ui.theme.DroidCommandTheme
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal fun panelRequest(input: String): LlmRequest? {
    if (input.isBlank() || input.length > 2000) return null
    return LlmRequest(
        systemPrompt = "You are Victor Assistant. Answer briefly. You cannot see the screen, access apps or perform actions.",
        messages = listOf(Message(Role.USER, input.trim())),
        tools = emptyList(),
        temperature = 0.3,
        maxOutputTokens = 384,
    )
}

@AndroidEntryPoint
class AssistantPanelActivity : ComponentActivity() {
    @Inject
    lateinit var runtime: LocalModelRuntime

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // Only the gesture is useful. Never turn caller extras into a prompt.
        intent.replaceExtras(null as Bundle?)
        setContent {
            DroidCommandTheme {
                val scope = rememberCoroutineScope()
                val focus = LocalFocusManager.current
                var input by rememberDraft()
                var models by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                var selected by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf("Checking local models…") }
                LaunchedEffect(Unit) {
                    try {
                        models = withContext(Dispatchers.IO) { runtime.list().map { it.id to it.label } }
                        selected = models.firstOrNull()?.first
                        result = if (models.isEmpty()) "For local answers, import a GGUF model in Models." else ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        result = "Could not load local models. Open Chat to continue."
                    }
                }
                ModalBottomSheet(
                    onDismissRequest = { finish() },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Victor Assistant", style = MaterialTheme.typography.headlineSmall)
                        Text("Open Chat for voice and other providers. Panel text stays here.")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(onClick = {
                                startActivity(
                                    Intent(this@AssistantPanelActivity, MainActivity::class.java)
                                        .setAction(QuickAction.CHAT.intentAction)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                )
                                finish()
                            }) { Text("Open Chat") }
                            TextButton(onClick = { finish() }) { Text("Close") }
                        }
                        val id = selected
                        if (id != null) {
                            Text("On device • One question at a time", color = MaterialTheme.colorScheme.primary)
                            models.forEach { (key, label) ->
                                TextButton(enabled = !busy && key != id, onClick = {
                                    selected = key
                                    result = ""
                                }) { Text(if (key == id) "✓ $label" else label) }
                            }
                            OutlinedTextField(
                                value = input,
                                onValueChange = {
                                    input = it
                                    result = ""
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Ask a question") },
                                maxLines = 4,
                                isError = input.length > 2000,
                                supportingText = { Text("${input.length}/2000") },
                            )
                            Button(
                                enabled = !busy && input.isNotBlank() && input.length <= 2000,
                                onClick = {
                                    val request = panelRequest(input) ?: return@Button
                                    focus.clearFocus()
                                    busy = true
                                    result = ""
                                    scope.launch {
                                        try {
                                            val reply = withContext(Dispatchers.IO) {
                                                runtime.resources.pool?.provider(id)?.complete(request)
                                            }
                                            result = (reply as? LlmResponse.Text)?.content?.takeIf { it.isNotBlank() }
                                                ?: "No answer. Check the model in Chat."
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            result = "Local model unavailable. Try another model or open Chat."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text(if (busy) "Answering…" else "Ask locally") }
                        }
                        if (result.isNotEmpty()) SelectionContainer { Text(result) }
                    }
                }
            }
        }
    }
}

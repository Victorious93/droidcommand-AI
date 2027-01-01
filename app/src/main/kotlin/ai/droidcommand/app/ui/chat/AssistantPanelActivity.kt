package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.app.MainActivity
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.shortcuts.QuickAction
import ai.droidcommand.app.ui.components.rememberDraft
import ai.droidcommand.app.ui.theme.DroidCommandTheme
import ai.droidcommand.app.voice.VoiceRuntime
import ai.droidcommand.config.ApprenticeBook
import ai.droidcommand.config.AssistantMemory
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.ModelInputGuard
import ai.droidcommand.llm.ProviderType
import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.llm.routing.PolicyInference
import ai.droidcommand.llm.routing.RouteNeed
import ai.droidcommand.llm.routing.RouteResolver
import ai.droidcommand.llm.routing.RoutedProvider
import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal data class PanelTurn(val question: String, val answer: String)

internal fun panelRequest(input: String, history: List<PanelTurn> = emptyList()): LlmRequest? {
    if (input.isBlank() || input.length > 2000) return null
    return LlmRequest(
        systemPrompt = "You are Victor Assistant. Answer briefly. You cannot see the screen, access apps or perform actions.",
        messages = buildList {
            for (turn in history.takeLast(3)) {
                add(Message(Role.USER, turn.question.take(1000)))
                add(Message(Role.ASSISTANT, turn.answer.take(1500)))
            }
            add(Message(Role.USER, input.trim()))
        },
        tools = emptyList(),
        temperature = 0.3,
        maxOutputTokens = 384,
    )
}

private enum class PrivatePanel { MEMORY, APPRENTICE }

private const val ROUTED = "assistant:policy"

@AndroidEntryPoint
class AssistantPanelActivity : ComponentActivity() {
    @Inject
    lateinit var runtime: LocalModelRuntime

    @Inject
    lateinit var voiceRuntime: VoiceRuntime

    @Inject
    lateinit var inference: PolicyInference

    @Inject
    lateinit var resolver: RouteResolver

    @Inject
    lateinit var vault: EncryptedSecretsVault

    private fun unlocked(): Boolean = getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    private fun answer(id: String, policy: InferencePolicy, request: LlmRequest): String? {
        if (resolver.routeSettingsUnresolved() || inference.policy() != policy) return null
        val provider = if (id == ROUTED) {
            if (!policy.routed) return null
            val route = inference.provider(RouteNeed("Victor Assistant")) as? RoutedProvider.Ready ?: return null
            if (route.plan.policy != policy || inference.policy() != policy) return null
            route.provider
        } else {
            if (!policy.permits(ProviderType.LOCAL)) return null
            runtime.resources.pool?.provider(id) ?: return null
        }
        val safe = request.copy(messages = request.messages.map { it.copy(content = ModelInputGuard.protectText(it.content)) })
        return (provider.complete(safe) as? LlmResponse.Text)?.content?.takeIf { it.isNotBlank() }
    }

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
                var privatePanel by remember { mutableStateOf<PrivatePanel?>(null) }
                var history by remember { mutableStateOf(emptyList<PanelTurn>()) }
                var policy by remember { mutableStateOf(InferencePolicy.MANUAL) }
                var wakeReady by remember { mutableStateOf(false) }
                var wakeRequested by remember { mutableStateOf(false) }
                val audio = remember {
                    PanelVoice(applicationContext, voiceRuntime) { words ->
                        scope.launch {
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                input = listOf(input.trimEnd(), words).filter { it.isNotBlank() }.joinToString(" ")
                            }
                        }
                    }
                }
                val voice by audio.state.collectAsState()
                val wake by audio.wakeState.collectAsState()
                val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    if (!isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        audio.listen(granted && wakeRequested)
                    }
                }
                DisposableEffect(audio) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_PAUSE) {
                            audio.stop()
                            privatePanel = null
                        }
                    }
                    lifecycle.addObserver(observer)
                    onDispose {
                        lifecycle.removeObserver(observer)
                        audio.close()
                    }
                }
                LaunchedEffect(Unit) {
                    wakeReady = withContext(Dispatchers.IO) { runCatching { voiceRuntime.refresh().wakeWord }.getOrDefault(false) }
                }
                var models by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                var selected by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf("Checking local models…") }
                LaunchedEffect(Unit) {
                    try {
                        policy = withContext(Dispatchers.IO) { inference.policy() }
                        models = withContext(Dispatchers.IO) {
                            buildList {
                                if (policy.permits(ProviderType.LOCAL)) addAll(runtime.list().map { it.id to it.label })
                                if (policy.routed) add(ROUTED to "Chat policy · ${policy.label}")
                            }
                        }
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
                    val scroll = rememberScrollState()
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(scroll).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val page = privatePanel
                        if (page != null) {
                            val local = selected?.takeIf { it != ROUTED && policy.permits(ProviderType.LOCAL) }
                            val label = models.firstOrNull { it.first == local }?.second
                            val askLocal: (LlmRequest) -> String? = { request ->
                                if (local == null || !unlocked()) null else answer(local, policy, request)
                            }
                            when (page) {
                                PrivatePanel.MEMORY -> AssistantMemoryPanel(
                                    memory = remember { AssistantMemory(vault) },
                                    localLabel = label,
                                    askLocal = askLocal,
                                    close = { privatePanel = null },
                                )
                                PrivatePanel.APPRENTICE -> ApprenticePanel(
                                    book = remember { ApprenticeBook(vault) },
                                    scroll = scroll,
                                    localLabel = label,
                                    askLocal = askLocal,
                                    close = { privatePanel = null },
                                )
                            }
                            return@Column
                        }
                        Text("Victor Assistant", style = MaterialTheme.typography.headlineSmall)
                        Text("Review dictation before sending. Chat opens separately.")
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
                        fun openPrivatePanel(target: PrivatePanel) {
                            audio.stop()
                            focus.clearFocus()
                            if (unlocked()) {
                                privatePanel = target
                            } else {
                                result = "Unlock this phone to access private assistant features."
                            }
                        }
                        Row {
                            TextButton(enabled = !busy, onClick = { openPrivatePanel(PrivatePanel.MEMORY) }) { Text("Memory Vault") }
                            TextButton(enabled = !busy, onClick = { openPrivatePanel(PrivatePanel.APPRENTICE) }) { Text("Apprentice Mode") }
                        }
                        val music = musicAction(input)
                        PanelMusic(enabled = !busy && !voice.listening, suggested = music) {
                            audio.stop()
                            focus.clearFocus()
                        }
                        val id = selected
                        if (id != null) {
                            Text("Up to three recent exchanges • Cleared on close", color = MaterialTheme.colorScheme.primary)
                            models.forEach { (key, label) ->
                                TextButton(enabled = !busy && key != id, onClick = {
                                    audio.stop()
                                    history = emptyList()
                                    selected = key
                                    result = ""
                                }) { Text(if (key == id) "✓ $label" else label) }
                            }
                            if (id == ROUTED) {
                                Text(policy.description)
                                Text("Your question and recent exchanges follow this policy.")
                            }
                            if (history.isNotEmpty()) {
                                val latest = history.last()
                                Text(latest.question, style = MaterialTheme.typography.titleSmall)
                                SelectionContainer { Text(latest.answer) }
                                Row {
                                    TextButton(enabled = !busy, onClick = {
                                        if (voice.speaking) audio.stop() else audio.speak(latest.answer)
                                    }) { Text(if (voice.speaking) "Stop speech" else "Read aloud") }
                                    TextButton(enabled = !busy, onClick = {
                                        audio.stop()
                                        history = emptyList()
                                        input = ""
                                        result = ""
                                    }) { Text("New chat") }
                                }
                            }
                        }
                        Text("Dictation uses Android speech recognition, which may use a network.", style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(enabled = !busy, onClick = {
                                when {
                                    voice.listening || wake.enabled -> audio.stop()
                                    audio.permitted() -> audio.listen(false)
                                    else -> {
                                        wakeRequested = false
                                        permission.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            }) { Text(if (voice.listening || wake.enabled) "Stop mic" else "Dictate") }
                            if (wakeReady && !voice.listening && !wake.enabled) {
                                TextButton(enabled = !busy, onClick = {
                                    if (audio.permitted()) {
                                        audio.listen(true)
                                    } else {
                                        wakeRequested = true
                                        permission.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }) { Text("Enable wake word") }
                            }
                        }
                        if (wake.listeningForWakeWord) Text("Listening for wake word while this panel is open")
                        if (voice.listening) Text(voice.partial.ifBlank { "Listening…" })
                        (voice.error ?: wake.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        OutlinedTextField(
                            value = input,
                            onValueChange = {
                                input = it
                                result = ""
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(if (id == null) "Music command" else "Question or music command") },
                            maxLines = 4,
                            isError = input.length > 2000,
                            supportingText = { Text("${input.length}/2000") },
                        )
                        if (id != null && music == null) {
                            Button(
                                enabled = !busy && !voice.listening && input.isNotBlank() && input.length <= 2000,
                                onClick = {
                                    val question = input.trim()
                                    val request = panelRequest(input, history) ?: return@Button
                                    audio.stop()
                                    focus.clearFocus()
                                    busy = true
                                    result = ""
                                    scope.launch {
                                        try {
                                            val reply = withContext(Dispatchers.IO) { answer(id, policy, request) }
                                            if (reply == null) {
                                                result = "No answer. Check the model or reopen the panel if your Chat policy changed."
                                            } else {
                                                history = (history + PanelTurn(question, reply)).takeLast(3)
                                                input = ""
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            result = "Model unavailable. Try another model or open Chat."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text(if (busy) "Answering…" else if (id == ROUTED) "Ask with Chat policy" else "Ask locally") }
                        }
                        if (result.isNotEmpty()) SelectionContainer { Text(result) }
                    }
                }
            }
        }
    }
}

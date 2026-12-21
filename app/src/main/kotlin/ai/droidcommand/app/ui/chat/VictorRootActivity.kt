package ai.droidcommand.app.ui.chat

import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.ui.theme.DroidCommandTheme
import ai.droidcommand.llm.LlmResponse
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class VictorRootActivity : ComponentActivity() {
    @Inject
    lateinit var runtime: LocalModelRuntime

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val report = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        setIntent(Intent())
        val request = diagnosticRequest(report)
        if (request == null || savedInstanceState != null) {
            finish()
            return
        }
        val options = recoveryOptions(report)
        val ranking = rankingRequest(report)
        setContent {
            DroidCommandTheme {
                val scope = rememberCoroutineScope()
                var models by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                var chosen by remember { mutableStateOf<String?>(null) }
                var prioritize by remember { mutableStateOf(false) }
                var suggested by remember { mutableStateOf<RecoveryStep?>(null) }
                var busy by remember { mutableStateOf(false) }
                var status by remember { mutableStateOf("Checking imported GGUF models…") }
                LaunchedEffect(Unit) {
                    try {
                        models = withContext(Dispatchers.IO) { runtime.list().map { it.id to it.label } }
                        status = if (models.isEmpty()) "Import a GGUF model in Models, then share again." else ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status = "Could not list local models."
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("VictorRoot · Local review", style = MaterialTheme.typography.headlineSmall)
                        TextButton(onClick = { finish() }) { Text("Close") }
                        Text("Unverified snapshot. Local inference uses these readings and fixed instructions. No cloud, tools or automatic repairs.")
                        Text(request.messages.single().content)
                        Text("Choose an imported GGUF model", style = MaterialTheme.typography.titleMedium)
                        models.forEach { (id, label) ->
                            TextButton(enabled = !busy, onClick = {
                                suggested = null
                                chosen = id
                                status = ""
                             }) {
                                Text(if (chosen == id) "Selected · $label" else label)
                            }
                        }
                        if (ranking != null) {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    prioritize = !prioritize
                                    suggested = null
                                    status = ""
                                },
                            ) {
                                Text(if (prioritize) "Switch to explanation" else "Switch to model prioritization")
                            }
                            if (prioritize) Text("The model may pick one of the listed steps. Its free-form output is discarded.")
                        }
                        Button(
                            enabled = chosen != null && !busy,
                            onClick = {
                                val id = chosen
                                if (id != null && !busy && hasWindowFocus()) {
                                    val task = if (prioritize && ranking != null) ranking else request
                                    suggested = null
                                    busy = true
                                    status = "Generating locally…"
                                    scope.launch {
                                        try {
                                            val output = withContext(Dispatchers.IO) {
                                                if (runtime.list().none { it.id == id }) return@withContext null
                                                val reply = runtime.resources.pool?.provider(id)?.complete(task)
                                                if (reply is LlmResponse.Text && reply.content.isNotBlank()) {
                                                    reply.content.take(6000)
                                                } else {
                                                    null
                                                }
                                            }
                                            if (prioritize) {
                                                suggested = output?.let { rankedStep(report, it) }
                                                status = if (suggested == null) "No valid model selection. Review the steps manually." else "Model pick · ${suggested?.evidence}"
                                            } else {
                                                status = output ?: "No explanation returned."
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            status = "Local inference failed. Check the model and available memory."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            },
                        ) { Text(if (prioritize) "Prioritize locally" else "Explain locally") }
                        Text(status)
                        key(chosen, suggested, prioritize) {
                            RecoveryReview(options, suggested, busy)
                        }
                    }
                }
            }
        }
    }
}

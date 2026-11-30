package ai.droidcommand.app.ui.automation

import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.app.automation.AutomationAction
import ai.droidcommand.app.automation.AutomationKey
import ai.droidcommand.app.automation.AutomationKeyRegistry
import ai.droidcommand.app.automation.AutomationRunResult
import ai.droidcommand.app.automation.AutomationRunner
import ai.droidcommand.app.automation.VictorTaskerReviewQueue
import ai.droidcommand.app.automation.VictorTaskerReviewSchedule
import ai.droidcommand.app.automation.VictorTaskerTaskerSettings
import ai.droidcommand.app.automation.VictorTaskerWorkflow
import ai.droidcommand.app.automation.VictorTaskerWorkflowCodec
import ai.droidcommand.app.automation.VictorTaskerWorkflowRegistry
import ai.droidcommand.app.automation.VictorTaskerWorkflowRunner
import ai.droidcommand.app.prefs.AdvancedPrefs
import ai.droidcommand.llm.factory.AiSlashCommands
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import javax.inject.Inject

data class AutomationUiState(
    val keys: List<AutomationKey> = emptyList(),
    val workflows: List<VictorTaskerWorkflow> = emptyList(),
    val taskerRequestsEnabled: Boolean = false,
    val pendingTaskerWorkflowId: String? = null,
    val scheduledIntervals: Map<String, Int> = emptyMap(),
    val pendingScheduledReviews: List<String> = emptyList(),
    val allowedExecutables: Set<String> = emptySet(),
    /** True from the moment a run starts until it finishes, including while the approval dialog is open. */
    val running: Boolean = false,
    val lastRunLabel: String? = null,
    val lastRun: AutomationRunResult? = null,
    /** Why the last edit was refused, or what it did. */
    val message: String? = null,
)

/**
 * Presents automation keys for [AutomationScreen]. Keys live in app-private storage. A run blocks until the owner answers
 * the approval dialog, so it is dispatched on [Dispatchers.IO], never the main thread.
 */
@HiltViewModel
class AutomationViewModel @Inject constructor(
    @ApplicationContext context: Context,
    toolRunner: ToolRunner,
    private val advanced: AdvancedPrefs,
) : ViewModel() {
    private val appContext = context.applicationContext
    private val registry = AutomationKeyRegistry(File(context.filesDir, "automation"))
    private val keyRunner = AutomationRunner(toolRunner) { advanced.shellAllowlist() }
    private val workflowRegistry = VictorTaskerWorkflowRegistry(File(context.filesDir, "automation"))
    private val workflowRunner = VictorTaskerWorkflowRunner(keyRunner)

    // Saves take turns, so two quick edits cannot each write over the other's list.
    private val storage = Mutex()

    private val mutableState = MutableStateFlow(
        AutomationUiState(
            allowedExecutables = advanced.shellAllowlist(),
            taskerRequestsEnabled = VictorTaskerTaskerSettings.isEnabled(appContext),
            pendingTaskerWorkflowId = VictorTaskerTaskerSettings.pendingRequest(appContext),
            pendingScheduledReviews = VictorTaskerReviewQueue.pending(appContext),
        ),
    )
    val state: StateFlow<AutomationUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val (keys, flows) = storage.withLock {
                Pair(
                    runCatching { registry.load() }.getOrDefault(emptyList()),
                    runCatching { workflowRegistry.load() }.getOrDefault(emptyList()),
                )
            }
            val intervals = flows.mapNotNull { flow ->
                VictorTaskerReviewSchedule.interval(appContext, flow.id)?.let { flow.id to it }
            }.toMap()
            mutableState.update { it.copy(keys = keys, workflows = flows, scheduledIntervals = intervals) }
        }
    }

    /** Validates the form and saves the key. Nothing is saved when the form is refused. */
    fun addKey(label: String, shell: Boolean, executable: String, args: String, slashCommand: String) {
        val cleanLabel = label.trim()
        if (cleanLabel.isEmpty()) return refuse("Give the key a label.")
        val action = if (shell) {
            val program = executable.trim()
            if (program.isEmpty()) return refuse("Enter the executable to run, written exactly as you will allow it below.")
            AutomationAction.Shell(program, args.trim())
        } else {
            when (val parsed = AiSlashCommands.parse(slashCommand)) {
                is AiSlashCommands.Parsed.Command -> AutomationAction.Ai(parsed.providerId, parsed.prompt)
                is AiSlashCommands.Parsed.MissingPrompt -> return refuse("Add a prompt after /${parsed.command}.")
                AiSlashCommands.Parsed.NotCommand -> return refuse("Start with a command: /claude, /chatgpt, /gemini, /groq, /grok or /openrouter.")
            }
        }
        val key = AutomationKey(UUID.randomUUID().toString(), cleanLabel, action)
        viewModelScope.launch(Dispatchers.IO) {
            storage.withLock { persist(mutableState.value.keys + key, message = "Saved '${key.label}'.") }
        }
    }

    /**
     * External Tasker requests are off by default. The plugin receiver stores a
     * pending request and can only post a notification; it never executes code.
     */
    fun setTaskerRequestsEnabled(enabled: Boolean) {
        VictorTaskerTaskerSettings.setEnabled(appContext, enabled)
        if (!enabled) VictorTaskerTaskerSettings.clearPending(appContext)
        mutableState.update {
            it.copy(taskerRequestsEnabled = enabled, pendingTaskerWorkflowId = if (enabled) it.pendingTaskerWorkflowId else null)
        }
    }

    fun refreshTaskerRequest() {
        mutableState.update {
            it.copy(
                pendingTaskerWorkflowId = VictorTaskerTaskerSettings.pendingRequest(appContext),
                pendingScheduledReviews = VictorTaskerReviewQueue.pending(appContext),
            )
        }
    }

    /** Explicit opt-in for approximate WorkManager review reminders. */
    fun setReviewInterval(id: String, minutes: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            storage.withLock {
                if (mutableState.value.workflows.none { it.id == id }) {
                    refuse("Workflow no longer exists.")
                    return@withLock
                }
                val error = runCatching { VictorTaskerReviewSchedule.set(appContext, id, minutes) }.exceptionOrNull()
                if (error != null) {
                    refuse("Could not change reminder: " + (error.message ?: "unknown error"))
                    return@withLock
                }
                mutableState.update { current ->
                    val next = current.scheduledIntervals.toMutableMap()
                    if (minutes == null) next.remove(id) else next[id] = minutes
                    current.copy(
                        scheduledIntervals = next,
                        message = if (minutes == null) "Scheduled review turned off." else "Review reminder scheduled; execution still requires approval.",
                    )
                }
            }
        }
    }

    fun dismissScheduledReview(id: String) {
        VictorTaskerReviewQueue.dismiss(appContext, id)
        refreshTaskerRequest()
    }

    fun runScheduledReview(id: String) {
        val current = mutableState.value
        if (current.running || id !in current.pendingScheduledReviews) return
        dismissScheduledReview(id)
        if (current.workflows.none { it.id == id }) {
            refuse("Requested workflow has been removed.")
            return
        }
        runWorkflow(id)
    }

    fun dismissTaskerRequest() {
        VictorTaskerTaskerSettings.clearPending(appContext)
        mutableState.update { it.copy(pendingTaskerWorkflowId = null) }
    }

    fun runPendingTaskerWorkflow() {
        val current = mutableState.value
        if (current.running) return
        val id = current.pendingTaskerWorkflowId ?: return
        if (current.workflows.none { it.id == id }) {
            dismissTaskerRequest()
            return refuse("Requested workflow no longer exists.")
        }
        dismissTaskerRequest()
        runWorkflow(id)
    }

    /** A workflow references existing keys; deleting a key safely invalidates its dependent workflows. */
    fun addWorkflow(label: String, stepIds: List<String>) {
        val cleanLabel = label.trim()
        val workflow = VictorTaskerWorkflow(UUID.randomUUID().toString(), cleanLabel, stepIds.toList())
        if (!VictorTaskerWorkflowCodec.valid(workflow)) {
            return refuse("Enter a workflow name and 1–32 steps.")
        }
        if (stepIds.any { id -> mutableState.value.keys.none { it.id == id } }) {
            return refuse("At least one selected automation key is no longer available.")
        }
        viewModelScope.launch(Dispatchers.IO) {
            storage.withLock { persistWorkflows(mutableState.value.workflows + workflow, "Saved workflow '" + cleanLabel + "'.") }
        }
    }

    fun deleteWorkflow(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            storage.withLock {
                runCatching { VictorTaskerReviewSchedule.set(appContext, id, null) }
                VictorTaskerReviewQueue.dismiss(appContext, id)
                persistWorkflows(mutableState.value.workflows.filterNot { it.id == id }, "Removed workflow.")
                mutableState.update { current ->
                    current.copy(
                        scheduledIntervals = current.scheduledIntervals - id,
                        pendingScheduledReviews = current.pendingScheduledReviews - id,
                    )
                }
            }
        }
    }

    fun runWorkflow(id: String) {
        val current = mutableState.value
        if (current.running) return
        val workflow = current.workflows.firstOrNull { it.id == id } ?: return
        mutableState.update { it.copy(running = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { workflowRunner.run(workflow, current.keys) }
                .getOrElse { AutomationRunResult(false, it.message ?: "Workflow failed.") }
            mutableState.update {
                it.copy(
                    running = false,
                    lastRunLabel = workflow.label,
                    lastRun = result.copy(text = result.text.take(MAX_RESULT_CHARS)),
                )
            }
        }
    }

    private fun persistWorkflows(workflows: List<VictorTaskerWorkflow>, message: String) {
        val saved = runCatching { workflowRegistry.save(workflows) }.isSuccess
        mutableState.update {
            if (saved) {
                it.copy(workflows = workflows, message = message)
            } else {
                it.copy(message = "The workflows could not be saved.")
            }
        }
    }

    fun deleteKey(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            storage.withLock { persist(mutableState.value.keys.filterNot { it.id == id }, message = null) }
        }
    }

    fun runKey(id: String) {
        val current = mutableState.value
        if (current.running) return
        val key = current.keys.firstOrNull { it.id == id } ?: return
        mutableState.update { it.copy(running = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { keyRunner.run(key) }
                .getOrElse { AutomationRunResult(false, it.message ?: "The key could not run.") }
            mutableState.update {
                it.copy(
                    running = false,
                    lastRunLabel = key.label,
                    lastRun = result.copy(text = result.text.take(MAX_RESULT_CHARS)),
                )
            }
        }
    }

    fun addAllowedExecutable(raw: String) {
        val entry = raw.trim()
        when {
            entry.isEmpty() -> refuse("Enter an executable to allow.")
            '\n' in entry || '\r' in entry -> refuse("An executable name cannot contain a line break.")
            entry.length > MAX_ENTRY_CHARS -> refuse("That entry is too long.")
            else -> saveAllowlist(mutableState.value.allowedExecutables + entry, "Allowed '$entry'.")
        }
    }

    fun removeAllowedExecutable(entry: String) {
        saveAllowlist(mutableState.value.allowedExecutables - entry, "Removed '$entry'.")
    }

    private fun saveAllowlist(next: Set<String>, message: String) {
        advanced.setShellAllowlist(next)
        mutableState.update { it.copy(allowedExecutables = next, message = message) }
    }

    private fun refuse(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    /** Writes the list. A storage failure is shown, not thrown, so it cannot crash the app. */
    private fun persist(keys: List<AutomationKey>, message: String?) {
        val saved = runCatching { registry.save(keys) }.isSuccess
        mutableState.update {
            if (saved) it.copy(keys = keys, message = message) else it.copy(message = "The keys could not be saved to storage.")
        }
    }

    private companion object {
        const val MAX_RESULT_CHARS = 4_000
        const val MAX_ENTRY_CHARS = 512
    }
}

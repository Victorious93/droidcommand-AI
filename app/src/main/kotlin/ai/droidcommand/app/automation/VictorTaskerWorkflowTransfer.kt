package ai.droidcommand.app.automation

import ai.droidcommand.llm.factory.CloudProviderCatalog
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * VictorTasker workflow import/export as JSON (format [FORMAT], version [VERSION]; version 1 files are still read).
 *
 * Export writes each workflow with the full description of its steps (label + shell executable/args, or AI provider
 * id/prompt) so it can be moved to another phone. It never writes API keys, vault ids, allowlists, schedules, pending
 * reviews or internal ids, and refuses outright if any step text looks like a credential.
 *
 * Import is strict and fail-closed: the whole file is rejected if it is too large, is not the expected format or
 * version, has any unknown field, unknown action or unknown AI provider, breaks a size or step limit (1–32 steps), or
 * contains something that looks like a credential. Importing only saves keys and workflows; it never runs anything,
 * never adds an executable to the allowlist and never turns on a review reminder.
 *
 * Example:
 * ```
 * {"format":"victortasker.workflows","version":2,"workflows":[{"label":"Morning","steps":[
 *   {"label":"List","action":"shell","executable":"ls","args":"-la"},
 *   {"label":"Ask","action":"ai","provider":"anthropic","prompt":"Summarise my day","when":"previous_succeeded"}]}]}
 * ```
 * Version 2 adds optional step fields `when` (`always`, `previous_succeeded`, `previous_failed`,
 * `previous_output_contains` + `outputContains`), `maxAttempts` (1–3, shell only), `timeoutSeconds` (5–900),
 * `onSuccess` / `onFailure` (`next`, `stop`, `step:N` forward only) and workflow `totalTimeoutSeconds` (10–3600).
 * ```
 * ```
 */
object VictorTaskerWorkflowTransfer {
    const val FORMAT = "victortasker.workflows"

    /** Version written by [export]. Version 1 files (no step options) are still accepted. */
    const val VERSION = 2
    const val MAX_BYTES = 128 * 1024
    const val MAX_WORKFLOWS = 50
    const val MAX_LABEL_CHARS = 100
    const val MAX_EXECUTABLE_CHARS = 128
    const val MAX_ARGS_CHARS = 2_000
    const val MAX_PROMPT_CHARS = 8_000
    const val ACTION_SHELL = "shell"
    const val ACTION_AI = "ai"

    private val TOP_FIELDS = setOf("format", "version", "workflows")
    private val WORKFLOW_FIELDS = setOf("label", "steps")
    private val SHELL_FIELDS = setOf("label", "action", "executable", "args")
    private val AI_FIELDS = setOf("label", "action", "provider", "prompt")

    /** Optional step-control fields, allowed from version 2. */
    private val OPTION_FIELDS = setOf("when", "outputContains", "maxAttempts", "timeoutSeconds", "onSuccess", "onFailure")
    private const val TOTAL_TIMEOUT_FIELD = "totalTimeoutSeconds"
    private val pretty = Json { prettyPrint = true }

    /** One step as it appears in a file, before it is matched to (or saved as) an [AutomationKey]. */
    data class StepSpec(val label: String, val action: AutomationAction)

    data class WorkflowSpec(
        val label: String,
        val steps: List<StepSpec>,
        /** Empty, or one entry per step. */
        val stepOptions: List<VictorTaskerStepOptions> = emptyList(),
        val totalTimeoutSeconds: Int = VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS,
    ) {
        fun optionsFor(index: Int): VictorTaskerStepOptions = stepOptions.getOrNull(index) ?: VictorTaskerStepOptions()
    }

    sealed class ExportResult {
        data class Exported(val json: String, val workflowCount: Int) : ExportResult()
        data class Refused(val reason: String) : ExportResult()
    }

    sealed class ParseResult {
        data class Parsed(val workflows: List<WorkflowSpec>) : ParseResult()
        data class Rejected(val reason: String) : ParseResult()
    }

    // ---- export ----

    fun export(workflows: List<VictorTaskerWorkflow>, keys: List<AutomationKey>): ExportResult {
        if (workflows.isEmpty()) return ExportResult.Refused("There are no workflows to export.")
        if (workflows.size > MAX_WORKFLOWS) return ExportResult.Refused("Export at most $MAX_WORKFLOWS workflows at a time.")
        val byId = keys.associateBy { it.id }
        val specs = workflows.map { workflow ->
            if (!VictorTaskerWorkflowCodec.valid(workflow)) {
                return ExportResult.Refused("Workflow '${workflow.label}' is not valid, so nothing was exported.")
            }
            val steps = workflow.stepIds.map { id ->
                byId[id] ?: return ExportResult.Refused("Workflow '${workflow.label}' uses a deleted key. Edit it first.")
            }
            val normal = workflow.normalized()
            val spec = WorkflowSpec(normal.label, steps.map { StepSpec(it.label, it.action) }, normal.stepOptions, normal.totalTimeoutSeconds)
            validate(spec)?.let { return ExportResult.Refused("Workflow '${workflow.label}': $it. Nothing was exported.") }
            spec
        }
        val array = JsonArray(
            specs.map { spec ->
                buildJsonObject {
                    put("label", spec.label)
                    if (spec.totalTimeoutSeconds != VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS) {
                        put(TOTAL_TIMEOUT_FIELD, spec.totalTimeoutSeconds)
                    }
                    put("steps", JsonArray(spec.steps.mapIndexed { index, step -> stepJson(step, spec.optionsFor(index)) }))
                }
            },
        )
        val document = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("workflows", array)
        }
        val json = pretty.encodeToString(JsonObject.serializer(), document)
        if (json.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            return ExportResult.Refused("The export is too large. Export fewer workflows at a time.")
        }
        return ExportResult.Exported(json, workflows.size)
    }

    private fun stepJson(step: StepSpec, options: VictorTaskerStepOptions): JsonObject = buildJsonObject {
        put("label", step.label)
        when (val action = step.action) {
            is AutomationAction.Shell -> {
                put("action", ACTION_SHELL)
                put("executable", action.executable)
                put("args", action.args)
            }
            is AutomationAction.Ai -> {
                put("action", ACTION_AI)
                put("provider", action.providerId)
                put("prompt", action.prompt)
            }
        }
        val defaults = VictorTaskerStepOptions()
        if (options.condition != defaults.condition) {
            put("when", VictorTaskerStepOptionsCodec.conditionName(options.condition))
            (options.condition as? VictorTaskerCondition.PreviousOutputContains)?.let { put("outputContains", it.text) }
        }
        if (options.maxAttempts != defaults.maxAttempts) put("maxAttempts", options.maxAttempts)
        if (options.timeoutSeconds != defaults.timeoutSeconds) put("timeoutSeconds", options.timeoutSeconds)
        if (options.onSuccess != defaults.onSuccess) put("onSuccess", VictorTaskerStepOptionsCodec.routeName(options.onSuccess))
        if (options.onFailure != defaults.onFailure) put("onFailure", VictorTaskerStepOptionsCodec.routeName(options.onFailure))
    }

    // ---- import ----

    fun parse(text: String): ParseResult {
        if (text.isBlank()) return reject("Paste a VictorTasker export first.")
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return reject("The file is larger than ${MAX_BYTES / 1024} KB.")
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return reject("This is not valid JSON.")
        } catch (_: IllegalArgumentException) {
            return reject("This is not valid JSON.")
        }
        val top = root as? JsonObject ?: return reject("The file must be a JSON object.")
        unknownField(top, TOP_FIELDS)?.let { return reject("Unknown field '$it'.") }
        if (string(top["format"]) != FORMAT) return reject("This is not a VictorTasker workflow export.")
        val version = top["version"]
        val versionNumber = (version as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
            ?: return reject("Missing or invalid 'version'.")
        if (versionNumber > VERSION) return reject("Made by a newer VictorTasker (version $versionNumber). Update the app first.")
        if (versionNumber < 1) return reject("Unsupported version $versionNumber.")
        val withOptions = versionNumber >= 2
        val list = top["workflows"] as? JsonArray ?: return reject("'workflows' must be a list.")
        if (list.isEmpty()) return reject("The file has no workflows.")
        if (list.size > MAX_WORKFLOWS) return reject("At most $MAX_WORKFLOWS workflows can be imported at once.")
        val specs = list.mapIndexed { index, element ->
            val where = "Workflow ${index + 1}"
            val obj = element as? JsonObject ?: return reject("$where must be an object.")
            unknownField(obj, if (withOptions) WORKFLOW_FIELDS + TOTAL_TIMEOUT_FIELD else WORKFLOW_FIELDS)?.let {
                return reject("$where: unknown field '$it'.")
            }
            val label = string(obj["label"]) ?: return reject("$where: 'label' must be text.")
            val totalTimeout = if (obj.containsKey(TOTAL_TIMEOUT_FIELD)) {
                int(obj[TOTAL_TIMEOUT_FIELD]) ?: return reject("$where: '$TOTAL_TIMEOUT_FIELD' must be a whole number.")
            } else {
                VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS
            }
            val steps = obj["steps"] as? JsonArray ?: return reject("$where: 'steps' must be a list.")
            if (steps.size !in 1..VictorTaskerWorkflowCodec.MAX_STEPS) {
                return reject("$where: needs 1–${VictorTaskerWorkflowCodec.MAX_STEPS} steps.")
            }
            val parsedSteps = steps.mapIndexed { stepIndex, stepElement ->
                parseStep(stepElement, withOptions).getOrElse { return reject("$where, step ${stepIndex + 1}: ${it.message}") }
            }
            val options = parsedSteps.map { it.second }
            WorkflowSpec(label, parsedSteps.map { it.first }, if (options.all { it.isDefault }) emptyList() else options, totalTimeout).also { spec -> validate(spec)?.let { return reject("$where: $it") } }
        }
        return ParseResult.Parsed(specs)
    }

    private fun parseStep(element: JsonElement, withOptions: Boolean): Result<Pair<StepSpec, VictorTaskerStepOptions>> {
        val obj = element as? JsonObject ?: return failure("must be an object")
        val extra = if (withOptions) OPTION_FIELDS else emptySet()
        val label = string(obj["label"]) ?: return failure("'label' must be text")
        val action = when (string(obj["action"])) {
            ACTION_SHELL -> {
                unknownField(obj, SHELL_FIELDS + extra)?.let { return failure("unknown field '$it'") }
                val executable = string(obj["executable"]) ?: return failure("'executable' must be text")
                val args = string(obj["args"]) ?: return failure("'args' must be text")
                AutomationAction.Shell(executable, args)
            }
            ACTION_AI -> {
                unknownField(obj, AI_FIELDS + extra)?.let { return failure("unknown field '$it'") }
                val provider = string(obj["provider"]) ?: return failure("'provider' must be text")
                val prompt = string(obj["prompt"]) ?: return failure("'prompt' must be text")
                AutomationAction.Ai(provider, prompt)
            }
            null -> return failure("'action' must be text")
            else -> return failure("unknown action (only '$ACTION_SHELL' and '$ACTION_AI' are allowed)")
        }
        val options = parseOptions(obj).getOrElse { return Result.failure(it) }
        return Result.success(StepSpec(label, action) to options)
    }

    private fun parseOptions(obj: JsonObject): Result<VictorTaskerStepOptions> {
        val defaults = VictorTaskerStepOptions()
        val whenName = if (obj.containsKey("when")) string(obj["when"]) ?: return failure("'when' must be text") else "always"
        val text = if (obj.containsKey("outputContains")) string(obj["outputContains"]) ?: return failure("'outputContains' must be text") else null
        if (text != null && whenName != "previous_output_contains") return failure("'outputContains' needs \"when\": \"previous_output_contains\"")
        val condition = VictorTaskerStepOptionsCodec.parseCondition(whenName, text.orEmpty()) ?: return failure("unknown 'when' value")
        fun number(name: String, default: Int): Int? = if (obj.containsKey(name)) int(obj[name]) else default
        fun route(name: String, default: VictorTaskerRoute): VictorTaskerRoute? =
            if (obj.containsKey(name)) string(obj[name])?.let(VictorTaskerStepOptionsCodec::parseRoute) else default
        return Result.success(
            VictorTaskerStepOptions(
                condition = condition,
                maxAttempts = number("maxAttempts", defaults.maxAttempts) ?: return failure("'maxAttempts' must be a whole number"),
                timeoutSeconds = number("timeoutSeconds", defaults.timeoutSeconds) ?: return failure("'timeoutSeconds' must be a whole number"),
                onSuccess = route("onSuccess", defaults.onSuccess) ?: return failure("'onSuccess' must be \"next\", \"stop\" or \"step:N\""),
                onFailure = route("onFailure", defaults.onFailure) ?: return failure("'onFailure' must be \"next\", \"stop\" or \"step:N\""),
            ),
        )
    }

    /** Shared rules for both directions. Null when the workflow is acceptable, otherwise the reason. */
    fun validate(spec: WorkflowSpec): String? {
        labelProblem(spec.label)?.let { return "name $it" }
        if (spec.steps.size !in 1..VictorTaskerWorkflowCodec.MAX_STEPS) return "needs 1–${VictorTaskerWorkflowCodec.MAX_STEPS} steps"
        if (spec.stepOptions.isNotEmpty() && spec.stepOptions.size != spec.steps.size) return "step options do not match the steps"
        if (spec.totalTimeoutSeconds !in VictorTaskerStepOptions.MIN_TOTAL_TIMEOUT_SECONDS..VictorTaskerStepOptions.MAX_TOTAL_TIMEOUT_SECONDS) {
            return "total time limit must be ${VictorTaskerStepOptions.MIN_TOTAL_TIMEOUT_SECONDS}–${VictorTaskerStepOptions.MAX_TOTAL_TIMEOUT_SECONDS} seconds"
        }
        spec.steps.forEachIndexed { index, step ->
            val where = "step ${index + 1}"
            labelProblem(step.label)?.let { return "$where name $it" }
            val options = spec.optionsFor(index)
            VictorTaskerStepOptions.problem(options, index, spec.steps.size)?.let { return "$where: $it" }
            if (step.action is AutomationAction.Ai && options.maxAttempts > 1) return "$where: AI steps run once and cannot be retried"
            (options.condition as? VictorTaskerCondition.PreviousOutputContains)?.let {
                if (looksLikeSecret(it.text)) return "$where looks like it contains a password or API key"
            }
            when (val action = step.action) {
                is AutomationAction.Shell -> {
                    val exe = action.executable
                    if (exe.isBlank() || exe.length > MAX_EXECUTABLE_CHARS || exe.any { it.isWhitespace() || it.isISOControl() }) {
                        return "$where has an invalid executable"
                    }
                    if (action.args.length > MAX_ARGS_CHARS || action.args.any { it.isISOControl() }) {
                        return "$where has invalid arguments"
                    }
                }
                is AutomationAction.Ai -> {
                    if (CloudProviderCatalog.byId(action.providerId) == null) return "$where uses an unknown AI provider"
                    if (action.prompt.isBlank() || action.prompt.length > MAX_PROMPT_CHARS) return "$where has an empty or too long prompt"
                }
            }
            if (stepTexts(step).any(::looksLikeSecret)) return "$where looks like it contains a password or API key"
        }
        if (looksLikeSecret(spec.label)) return "name looks like it contains a password or API key"
        return null
    }

    private fun stepTexts(step: StepSpec): List<String> = when (val action = step.action) {
        is AutomationAction.Shell -> listOf(step.label, action.executable, action.args)
        is AutomationAction.Ai -> listOf(step.label, action.prompt)
    }

    private fun labelProblem(label: String): String? = when {
        label.isBlank() -> "is empty"
        label.length > MAX_LABEL_CHARS -> "is longer than $MAX_LABEL_CHARS characters"
        label.any { it.isISOControl() } -> "contains a line break or control character"
        else -> null
    }

    private val SECRET_PATTERNS = listOf(
        Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----"""),
        Regex("""\bsk-(?:ant-|proj-|or-)?[A-Za-z0-9_-]{20,}"""),
        Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}"""),
        Regex("""\bgithub_pat_[A-Za-z0-9_]{30,}"""),
        Regex("""\bgsk_[A-Za-z0-9]{20,}"""),
        Regex("""\bxai-[A-Za-z0-9]{20,}"""),
        Regex("""\bxox[abprs]-[A-Za-z0-9-]{10,}"""),
        Regex("""\bAKIA[0-9A-Z]{16}\b"""),
        Regex("""\bAIza[0-9A-Za-z_-]{30,}"""),
        Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]{20,}"""),
        Regex("""(?i)\b(?:password|passwd|api[_-]?key|secret|token)\s*[=:]\s*\S{6,}"""),
    )

    /** Conservative credential detector: better to refuse a file than to move a key between phones in plain text. */
    fun looksLikeSecret(text: String): Boolean = SECRET_PATTERNS.any { it.containsMatchIn(text) }

    private fun unknownField(obj: JsonObject, allowed: Set<String>): String? = obj.keys.firstOrNull { it !in allowed }

    private fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun int(element: JsonElement?): Int? = (element as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()

    private fun reject(reason: String) = ParseResult.Rejected(reason)

    private fun <T> failure(reason: String): Result<T> = Result.failure(IllegalArgumentException(reason))
}

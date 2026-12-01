package ai.droidcommand.app.automation

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * VictorTasker workflow: ordered steps referencing existing approved automation keys. No unchecked shell strings or
 * implicit privileges. [stepOptions] is either empty (every step uses [VictorTaskerStepOptions] defaults, i.e. the
 * original linear behaviour) or has exactly one entry per step. [totalTimeoutSeconds] bounds the whole run.
 */
data class VictorTaskerWorkflow(
    val id: String,
    val label: String,
    val stepIds: List<String>,
    val stepOptions: List<VictorTaskerStepOptions> = emptyList(),
    val totalTimeoutSeconds: Int = VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS,
) {
    fun optionsFor(index: Int): VictorTaskerStepOptions = stepOptions.getOrNull(index) ?: VictorTaskerStepOptions()

    /** Options aligned one-to-one with [stepIds], filling defaults. */
    fun alignedOptions(): List<VictorTaskerStepOptions> = stepIds.indices.map(::optionsFor)

    /** Drops the options list when every step uses defaults, so equality and storage stay simple. */
    fun normalized(): VictorTaskerWorkflow =
        if (stepOptions.isNotEmpty() && stepOptions.all { it.isDefault }) copy(stepOptions = emptyList()) else this
}

object VictorTaskerWorkflowCodec {
    const val MAX_STEPS = 32
    private val utf8 = Charsets.UTF_8.name()

    fun valid(workflow: VictorTaskerWorkflow): Boolean = problem(workflow) == null

    /** Null when [workflow] can be saved and run, otherwise a plain reason. */
    fun problem(workflow: VictorTaskerWorkflow): String? {
        if (workflow.id.isBlank()) return "missing id"
        if (workflow.label.isBlank() || workflow.label.length > 100) return "name must be 1–100 characters"
        if (workflow.stepIds.isEmpty() || workflow.stepIds.size > MAX_STEPS) return "needs 1–$MAX_STEPS steps"
        if (!workflow.stepIds.all { it.isNotBlank() && it.length <= 128 }) return "a step reference is invalid"
        if (workflow.stepOptions.isNotEmpty() && workflow.stepOptions.size != workflow.stepIds.size) return "step options do not match the steps"
        if (workflow.totalTimeoutSeconds !in VictorTaskerStepOptions.MIN_TOTAL_TIMEOUT_SECONDS..VictorTaskerStepOptions.MAX_TOTAL_TIMEOUT_SECONDS) {
            return "total time limit must be ${VictorTaskerStepOptions.MIN_TOTAL_TIMEOUT_SECONDS}–${VictorTaskerStepOptions.MAX_TOTAL_TIMEOUT_SECONDS} seconds"
        }
        workflow.stepOptions.forEachIndexed { index, options ->
            VictorTaskerStepOptions.problem(options, index, workflow.stepIds.size)?.let { return "step ${index + 1}: $it" }
        }
        return null
    }

    /**
     * v1 lines (id, label, step ids) are still written for plain workflows so older builds keep reading them.
     * Workflows with step options or a non-default total time limit are written as v2: the v1 fields followed by
     * one options field per step and the total time limit.
     */
    fun encode(workflow: VictorTaskerWorkflow): String {
        val normal = workflow.normalized()
        require(valid(normal)) { "Invalid VictorTasker workflow" }
        val fields = if (normal.stepOptions.isEmpty() && normal.totalTimeoutSeconds == VictorTaskerStepOptions.DEFAULT_TOTAL_TIMEOUT_SECONDS) {
            listOf("v1", normal.id, normal.label) + normal.stepIds
        } else {
            listOf("v2", normal.id, normal.label, normal.totalTimeoutSeconds.toString(), normal.stepIds.size.toString()) +
                normal.stepIds + normal.alignedOptions().map(VictorTaskerStepOptionsCodec::encode)
        }
        return fields.joinToString("\t") { URLEncoder.encode(it, utf8) }
    }

    fun decode(line: String): VictorTaskerWorkflow? {
        val parts = line.split("\t")
        if (parts.size !in 4..(2 * MAX_STEPS + 5)) return null
        val decoded = try {
            parts.map { URLDecoder.decode(it, utf8) }
        } catch (_: IllegalArgumentException) {
            return null
        }
        val workflow = when (decoded[0]) {
            "v1" -> if (parts.size > MAX_STEPS + 3) null else VictorTaskerWorkflow(decoded[1], decoded[2], decoded.drop(3))
            "v2" -> decodeV2(decoded)
            else -> null
        }
        return workflow?.normalized()?.takeIf(::valid)
    }

    private fun decodeV2(fields: List<String>): VictorTaskerWorkflow? {
        if (fields.size < 7) return null
        val total = fields[3].toIntOrNull() ?: return null
        val count = fields[4].toIntOrNull() ?: return null
        if (count !in 1..MAX_STEPS || fields.size != 5 + 2 * count) return null
        val steps = fields.subList(5, 5 + count)
        val options = fields.subList(5 + count, 5 + 2 * count).map { VictorTaskerStepOptionsCodec.decode(it) ?: return null }
        return VictorTaskerWorkflow(fields[1], fields[2], steps.toList(), options, total)
    }
}

/** Compact `name=value;…` form for one step's options inside a registry line. Pure and strict. */
object VictorTaskerStepOptionsCodec {
    fun encode(options: VictorTaskerStepOptions): String = listOf(
        "when=" + conditionName(options.condition),
        "text=" + ((options.condition as? VictorTaskerCondition.PreviousOutputContains)?.text ?: ""),
        "tries=" + options.maxAttempts,
        "timeout=" + options.timeoutSeconds,
        "ok=" + routeName(options.onSuccess),
        "fail=" + routeName(options.onFailure),
    ).joinToString(";") { pair -> pair.substringBefore('=') + "=" + URLEncoder.encode(pair.substringAfter('='), Charsets.UTF_8.name()) }

    fun decode(text: String): VictorTaskerStepOptions? {
        val map = text.split(";").associate { part ->
            val name = part.substringBefore('=', "")
            val value = try {
                URLDecoder.decode(part.substringAfter('=', ""), Charsets.UTF_8.name())
            } catch (_: IllegalArgumentException) {
                return null
            }
            name to value
        }
        if (map.keys != setOf("when", "text", "tries", "timeout", "ok", "fail")) return null
        val condition = parseCondition(map.getValue("when"), map.getValue("text")) ?: return null
        return VictorTaskerStepOptions(
            condition = condition,
            maxAttempts = map.getValue("tries").toIntOrNull() ?: return null,
            timeoutSeconds = map.getValue("timeout").toIntOrNull() ?: return null,
            onSuccess = parseRoute(map.getValue("ok")) ?: return null,
            onFailure = parseRoute(map.getValue("fail")) ?: return null,
        )
    }

    fun conditionName(condition: VictorTaskerCondition): String = when (condition) {
        VictorTaskerCondition.Always -> "always"
        VictorTaskerCondition.PreviousSucceeded -> "previous_succeeded"
        VictorTaskerCondition.PreviousFailed -> "previous_failed"
        is VictorTaskerCondition.PreviousOutputContains -> "previous_output_contains"
    }

    fun parseCondition(name: String, text: String): VictorTaskerCondition? = when (name) {
        "always" -> VictorTaskerCondition.Always
        "previous_succeeded" -> VictorTaskerCondition.PreviousSucceeded
        "previous_failed" -> VictorTaskerCondition.PreviousFailed
        "previous_output_contains" -> VictorTaskerCondition.PreviousOutputContains(text)
        else -> null
    }

    /** `next`, `stop` or `step:N` with N 1-based, as shown to the owner. */
    fun routeName(route: VictorTaskerRoute): String = when (route) {
        VictorTaskerRoute.Next -> "next"
        VictorTaskerRoute.Stop -> "stop"
        is VictorTaskerRoute.GoTo -> "step:" + (route.stepIndex + 1)
    }

    fun parseRoute(name: String): VictorTaskerRoute? = when {
        name == "next" -> VictorTaskerRoute.Next
        name == "stop" -> VictorTaskerRoute.Stop
        name.startsWith("step:") -> name.removePrefix("step:").toIntOrNull()?.takeIf { it >= 1 }?.let { VictorTaskerRoute.GoTo(it - 1) }
        else -> null
    }
}

class VictorTaskerWorkflowRegistry(private val directory: File) {
    fun load(): List<VictorTaskerWorkflow> {
        val file = File(directory, FILE_NAME)
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull(VictorTaskerWorkflowCodec::decode)
    }

    fun save(workflows: List<VictorTaskerWorkflow>) {
        require(workflows.all(VictorTaskerWorkflowCodec::valid))
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create automation directory" }
        val target = File(directory, FILE_NAME)
        val temporary = File(directory, "$FILE_NAME.tmp")
        try {
            temporary.writeText(workflows.joinToString("") { VictorTaskerWorkflowCodec.encode(it) + "\n" })
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } finally {
            temporary.delete()
        }
    }

    companion object {
        const val FILE_NAME = "victortasker-workflows.txt"
    }
}

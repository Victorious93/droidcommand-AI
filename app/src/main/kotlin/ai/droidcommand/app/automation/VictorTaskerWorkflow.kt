package ai.droidcommand.app.automation

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * VictorTasker v1: ordered, manually triggered workflows referencing existing
 * approved automation keys. No unchecked shell strings or implicit privileges.
 */
data class VictorTaskerWorkflow(
    val id: String,
    val label: String,
    val stepIds: List<String>,
)

object VictorTaskerWorkflowCodec {
    const val MAX_STEPS = 32
    private val utf8 = Charsets.UTF_8.name()

    fun valid(workflow: VictorTaskerWorkflow): Boolean =
        workflow.id.isNotBlank() &&
            workflow.label.isNotBlank() &&
            workflow.label.length <= 100 &&
            workflow.stepIds.isNotEmpty() &&
            workflow.stepIds.size <= MAX_STEPS &&
            workflow.stepIds.all { it.isNotBlank() && it.length <= 128 }

    fun encode(workflow: VictorTaskerWorkflow): String {
        require(valid(workflow)) { "Invalid VictorTasker workflow" }
        return (listOf("v1", workflow.id, workflow.label) + workflow.stepIds)
            .joinToString("\t") { URLEncoder.encode(it, utf8) }
    }

    fun decode(line: String): VictorTaskerWorkflow? {
        val parts = line.split("\t")
        if (parts.size !in 4..(MAX_STEPS + 3)) return null
        val decoded = try {
            parts.map { URLDecoder.decode(it, utf8) }
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (decoded[0] != "v1") return null
        val workflow = VictorTaskerWorkflow(decoded[1], decoded[2], decoded.drop(3))
        return workflow.takeIf(::valid)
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

/**
 * Every step uses AutomationRunner, which enforces the executable allowlist
 * and invokes the existing secure, approval-gated tool execution path.
 * Validate all references before starting to avoid partial runs from missing keys.
 */
class VictorTaskerWorkflowRunner(private val keyRunner: AutomationRunner) {
    fun run(workflow: VictorTaskerWorkflow, keys: List<AutomationKey>): AutomationRunResult {
        if (!VictorTaskerWorkflowCodec.valid(workflow)) {
            return AutomationRunResult(false, "Invalid workflow; no steps were executed.")
        }
        val byId = keys.associateBy { it.id }
        for (id in workflow.stepIds) {
            if (id !in byId) {
                return AutomationRunResult(false, "Missing automation key '$id'; no steps were executed.")
            }
        }
        for ((index, stepId) in workflow.stepIds.withIndex()) {
            val step = byId.getValue(stepId)
            val result = keyRunner.run(step)
            if (!result.succeeded) {
                return AutomationRunResult(
                    false,
                    "Step " + (index + 1) + "/" + workflow.stepIds.size + " (" + step.label + ") failed: " + result.text,
                )
            }
        }
        return AutomationRunResult(true, "Completed " + workflow.stepIds.size + " approved step(s).")
    }
}

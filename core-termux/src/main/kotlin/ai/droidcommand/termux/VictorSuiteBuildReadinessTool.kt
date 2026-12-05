package ai.droidcommand.termux

import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.build.AndroidBuildReadinessReport

/**
 * Runs the installed VictorSuite diagnostic through the existing approved Termux transport.
 * The report is advisory: it cannot grant execution or establish a working compiler.
 */
class VictorSuiteBuildReadinessTool(private val executor: TermuxExecutor) : Tool {
    override val spec = ToolSpec(
        name = "victorsuite_build_readiness",
        description = "Inspect Android build prerequisites in VictorSuite. Requires api and buildTools (e.g. 36 and 36.0.0). " +
            "Read-only; does not install, build, or verify execution. Requires the AI Coding Agents pack.",
        securityLevel = SecurityLevel.SENSITIVE,
        permissionCategory = PermissionCategory.TERMINAL,
        requiresConfirmation = true,
    )

    override fun execute(input: Map<String, String>): ToolResult {
        if (input.keys != setOf("api", "buildTools")) return ToolResult.Failure("Expected api and buildTools only")
        val api = input["api"]?.toIntOrNull()?.takeIf { it in 1..999 }
            ?: return ToolResult.Failure("Invalid Android API")
        val version = input["buildTools"]?.takeIf { it.length <= 24 && VERSION.matches(it) }
            ?: return ToolResult.Failure("Invalid build-tools version")
        if (!executor.isAvailable()) return ToolResult.Failure("VictorSuite RUN_COMMAND unavailable")
        val target = RunCommandContract.target()
        val command = TermuxCommand(
            executable = "python3",
            args = listOf(target.usrBin("vsbuild_doctor.py"), "--api", api.toString(), "--build-tools", version),
            timeoutMillis = 15_000,
        )
        return when (val result = executor.execute(command)) {
            is TermuxExecutionResult.Failure -> ToolResult.Failure("VictorSuite diagnostic transport failed")
            is TermuxExecutionResult.Success -> {
                if (result.exitCode !in 0..1) {
                    return ToolResult.Failure(
                        "Diagnostic unavailable or invalid configuration; install the AI Coding Agents pack and check SDK settings",
                    )
                }
                val report = AndroidBuildReadinessReport.parse(result.stdout, api, version)
                    ?: return ToolResult.Failure("Missing or invalid readiness report; check the installed AI Coding Agents pack")
                val expectedExit = if (report.unavailableChecks.isEmpty()) 0 else 1
                if (result.exitCode != expectedExit) return ToolResult.Failure("Diagnostic exit code contradicts readiness report")
                ToolResult.Success(
                    buildString {
                        appendLine("Android API ${report.requestedApi}, build-tools ${report.requestedBuildTools}, ${report.hostArch}")
                        appendLine("Status: ${report.status}")
                        report.checks.toSortedMap().forEach { (name, state) -> appendLine("$name: $state") }
                        append("Execution verified: false. A real approved smoke build is still required.")
                    },
                )
            }
        }
    }

    private companion object {
        val VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
    }
}

package ai.droidcommand.root

import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec

/**
 * Read-only tool that reports which root manager (Magisk, KernelSU family,
 * APatch) answers `su -v`, using [SuClientDetector].
 *
 * It sits behind the same root gate as [RootTool] (`requiresRoot = true`,
 * [SecurityLevel.ROOT], [PermissionCategory.ROOT]) on purpose: invoking `su`
 * can show the root manager's authorization prompt, so it must never run
 * from a passive check and needs the session's root switch plus an explicit
 * owner approval every time. This class does not reimplement that gate;
 * `SecureToolExecutor` enforces it. Nothing registers this tool by default.
 *
 * Takes no input (any supplied input is ignored; there is no command or
 * path to inject). The answer is the client's own label, a diagnostic only,
 * never an access decision and not proof that root works.
 */
class DetectRootClientTool(
    private val detector: SuClientCheck = SuClientDetector(),
    grantCapability: String? = null,
) : Tool {
    override val spec = ToolSpec(
        name = "detect_root_client",
        description = "Reports which root manager (Magisk, KernelSU family or APatch) answers `su -v`. " +
            "Read-only; may show the root manager's prompt.",
        requiresRoot = true,
        securityLevel = SecurityLevel.ROOT,
        grantCapability = grantCapability,
        permissionCategory = PermissionCategory.ROOT,
    )

    override fun execute(input: Map<String, String>): ToolResult {
        val report = detector.detect()
        return when (report.family) {
            SuClientFamily.UNAVAILABLE -> ToolResult.Failure(
                report.reason?.let { "The su version check could not run: $it" }
                    ?: "The su version check could not run (no su, nonzero exit, timeout or oversized reply).",
            )
            else -> ToolResult.Success(describe(report))
        }
    }

    internal fun describe(report: SuClientReport): String {
        val version = report.version?.let { " $it" }.orEmpty()
        return "Root manager (self-reported by su -v): ${report.family.label}$version. " +
            "This is a label only and does not prove root access works."
    }
}

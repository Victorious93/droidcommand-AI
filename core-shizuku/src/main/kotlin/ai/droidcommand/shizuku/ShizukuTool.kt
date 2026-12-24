package ai.droidcommand.shizuku

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import java.io.File

/**
 * Privileged Shizuku ops as `Tool`s. Names contain `shizuku`, so
 * [ai.droidcommand.security.ActionRiskClassifier] always requires a tap
 * (YOLO may waive like shell/root/Termux; Kali/pentest tokens are
 * untouched and still never auto-approved).
 *
 * Every invocation is `SENSITIVE` / `DEVICE_CONTROL`. The Android app
 * grants that category and still routes each call through
 * `SecureToolExecutor` → `ApprovalPrompt`. This class does not confirm
 * and does not talk to Shizuku APIs.
 */
enum class ShizukuToolKind(val toolName: String, val description: String) {
    EXEC(
        "run_shizuku_command",
        "Runs a command as the Shizuku/Sui privileged user (ADB shell or Sui). Always confirmed.",
    ),
    DEVICE_STATE(
        "shizuku_read_device_state",
        "Reads a small device-state snapshot via Shizuku (uid and a few build props). Always confirmed.",
    ),
    PACKAGE_INFO(
        "shizuku_read_package_info",
        "Reads a short summary of one installed app via Shizuku (version, SDK levels, install and update " +
            "times, installer, per-user state). Input 'package'. Read only. Always confirmed.",
    ),
    CRASH_LINES(
        "shizuku_read_crash_lines",
        "Reads the last few Java crashes of one installed app from the crash log via Shizuku, bounded. " +
            "Input 'package'. Read only. Always confirmed.",
    ),
    APK_INSTALL(
        "shizuku_install_apk",
        "Installs an APK the owner picked, with pm install over Shizuku, only if its SHA-256 matches. " +
            "Inputs 'package', 'sha256' and the staged 'apk_path'. Only a remote COMPANION_EXEC request may ask for it. Always confirmed.",
    ),
    PM_GRANT(
        "shizuku_pm_grant",
        "Grants a runtime permission to a package via pm grant over Shizuku. Always confirmed.",
    ),
    PERMISSION_GRANT(
        "shizuku_grant_runtime_permission",
        "Grants one runtime permission (the kind Android asks about, such as CAMERA or POST_NOTIFICATIONS) to one app " +
            "with pm grant over Shizuku. Inputs 'package' and 'permission' (full android.permission name). Always confirmed.",
    ),
    PERMISSION_REVOKE(
        "shizuku_revoke_runtime_permission",
        "Revokes one runtime permission from one app with pm revoke over Shizuku. Android stops the app if it is running. " +
            "Inputs 'package' and 'permission' (full android.permission name). Always confirmed.",
    ),
}

/**
 * [apkStagingDir] is the only folder [ShizukuToolKind.APK_INSTALL] will read an APK from (the app fills it only
 * from the owner's own file pick on the COMPANION_EXEC consent screen). Null leaves the install kind refusing.
 */
class ShizukuTool(
    private val shell: PrivilegedShell,
    private val kind: ShizukuToolKind,
    private val apkStagingDir: File? = null,
) : Tool {
    override val spec = ToolSpec(
        name = kind.toolName,
        description = kind.description,
        securityLevel = SecurityLevel.SENSITIVE,
        permissionCategory = PermissionCategory.DEVICE_CONTROL,
        requiresConfirmation = true,
        // A local planner or helper bot can never install an app; only a paired fleet app's request can.
        requiredInitiator = if (kind == ShizukuToolKind.APK_INSTALL) setOf(Initiator.REMOTE) else null,
    )

    override fun execute(input: Map<String, String>): ToolResult {
        if (!shell.isAvailable()) {
            return ToolResult.Failure(ShizukuCopy.UNAVAILABLE_FAILURE)
        }
        val result = when (kind) {
            ShizukuToolKind.EXEC -> {
                val executable = input["executable"]
                    ?: return ToolResult.Failure("Missing required input 'executable'")
                val args = input["args"]?.split(" ")?.filter { it.isNotEmpty() } ?: emptyList()
                val timeoutMs = input["timeoutMs"]?.toLongOrNull() ?: PrivilegedShell.DEFAULT_TIMEOUT_MS
                // onBehalfOf is displayed by ApprovalPrompt (it is in [input]) and is not executed.
                shell.exec(listOf(executable) + args, timeoutMs)
            }
            ShizukuToolKind.DEVICE_STATE -> shell.readDeviceState()
            ShizukuToolKind.PACKAGE_INFO -> {
                val pkg = input["package"] ?: return ToolResult.Failure("Missing required input 'package'")
                shell.readPackageInfo(pkg)
            }
            ShizukuToolKind.CRASH_LINES -> {
                val pkg = input["package"] ?: return ToolResult.Failure("Missing required input 'package'")
                shell.readCrashLines(pkg)
            }
            ShizukuToolKind.APK_INSTALL -> {
                val pkg = input["package"] ?: return ToolResult.Failure("Missing required input 'package'")
                val sha = input["sha256"] ?: return ToolResult.Failure("Missing required input 'sha256'")
                val path = input["apk_path"] ?: return ToolResult.Failure("No APK was picked")
                if (!PrivilegedNames.isSafeAndroidName(pkg)) return ToolResult.Failure("Invalid package name")
                if (!ApkInstallCheck.isSha256Hex(sha)) return ToolResult.Failure("Invalid SHA-256")
                val apk = stagedApk(path) ?: return ToolResult.Failure("The APK is not in the staging folder. Nothing was installed.")
                shell.installApk(apk, sha, pkg)
            }
            ShizukuToolKind.PM_GRANT -> {
                val pkg = input["package"] ?: return ToolResult.Failure("Missing required input 'package'")
                val permission = input["permission"] ?: return ToolResult.Failure("Missing required input 'permission'")
                shell.pmGrant(pkg, permission)
            }
            ShizukuToolKind.PERMISSION_GRANT, ShizukuToolKind.PERMISSION_REVOKE -> {
                val pkg = input["package"] ?: return ToolResult.Failure("Missing required input 'package'")
                val permission = input["permission"] ?: return ToolResult.Failure("Missing required input 'permission'")
                if (!PrivilegedNames.isSafeAndroidName(pkg)) return ToolResult.Failure("Invalid package name")
                if (!RuntimePermissions.isAllowed(permission)) {
                    return ToolResult.Failure("Only runtime permissions such as android.permission.CAMERA can be changed here. Nothing was changed.")
                }
                val grant = kind == ShizukuToolKind.PERMISSION_GRANT
                val changed = if (grant) shell.pmGrant(pkg, permission) else shell.pmRevoke(pkg, permission)
                if (changed is PrivilegedResult.Success && !changed.timedOut && changed.exitCode == 0) {
                    return ToolResult.Success(if (grant) "Granted $permission to $pkg." else "Revoked $permission from $pkg.")
                }
                changed
            }
        }
        return when (result) {
            is PrivilegedResult.Success -> if (result.timedOut) {
                ToolResult.Failure("Command timed out")
            } else if (result.exitCode == 0) {
                ToolResult.Success(result.stdout)
            } else {
                ToolResult.Failure("exited with code ${result.exitCode}: ${result.stderr.ifBlank { result.stdout }}")
            }
            is PrivilegedResult.Failure -> ToolResult.Failure(result.reason, result.cause)
        }
    }

    /** The canonical file for [path] only when it is a regular file directly inside [apkStagingDir]. */
    private fun stagedApk(path: String): File? {
        val dir = apkStagingDir?.let { runCatching { it.canonicalFile }.getOrNull() } ?: return null
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        return file.takeIf { it.parentFile == dir && it.isFile }
    }

    companion object {
        fun all(shell: PrivilegedShell, apkStagingDir: File? = null): List<ShizukuTool> =
            ShizukuToolKind.entries.map { ShizukuTool(shell, it, apkStagingDir) }

        /**
         * Every kind except [ShizukuToolKind.EXEC]. The Android app registers only these: an arbitrary privileged command
         * on a phone must go through VictorSuite, not DroidCommand's own Shizuku user service.
         */
        fun fixedPurpose(shell: PrivilegedShell, apkStagingDir: File? = null): List<ShizukuTool> =
            ShizukuToolKind.entries.filter { it != ShizukuToolKind.EXEC }.map { ShizukuTool(shell, it, apkStagingDir) }
    }
}

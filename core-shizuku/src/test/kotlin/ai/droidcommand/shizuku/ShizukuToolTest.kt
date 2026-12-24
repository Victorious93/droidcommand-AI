package ai.droidcommand.shizuku

import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class RecordingShell(
    private val available: Boolean = true,
    private val result: PrivilegedResult = PrivilegedResult.Success(0, "ok", "", false),
) : PrivilegedShell {
    var lastExec: List<String>? = null
    var lastTimeout: Long? = null
    var lastGrant: Pair<String, String>? = null
    var lastRevoke: Pair<String, String>? = null
    var deviceStateCalls = 0
    var lastPackageInfo: String? = null
    var lastCrashLines: String? = null
    var lastInstall: Triple<java.io.File, String, String>? = null

    override fun isAvailable(): Boolean = available

    override fun exec(argv: List<String>, timeoutMs: Long): PrivilegedResult {
        lastExec = argv
        lastTimeout = timeoutMs
        return result
    }

    override fun readDeviceState(): PrivilegedResult {
        deviceStateCalls++
        return result
    }

    override fun readPackageInfo(packageName: String): PrivilegedResult {
        lastPackageInfo = packageName
        return result
    }

    override fun readCrashLines(packageName: String): PrivilegedResult {
        lastCrashLines = packageName
        return result
    }

    override fun installApk(apk: java.io.File, expectedSha256: String, packageName: String): PrivilegedResult {
        lastInstall = Triple(apk, expectedSha256, packageName)
        return result
    }

    override fun pmGrant(packageName: String, permission: String): PrivilegedResult {
        lastGrant = packageName to permission
        return result
    }

    override fun pmRevoke(packageName: String, permission: String): PrivilegedResult {
        lastRevoke = packageName to permission
        return result
    }
}

class ShizukuToolTest {
    @Test
    fun `every kind is SENSITIVE DEVICE_CONTROL with shizuku in the name`() {
        ShizukuTool.all(NullPrivilegedShell()).forEach { tool ->
            assertEquals(false, tool.spec.requiresRoot)
            assertEquals(SecurityLevel.SENSITIVE, tool.spec.securityLevel)
            assertEquals(PermissionCategory.DEVICE_CONTROL, tool.spec.permissionCategory)
            assertTrue(tool.spec.requiresConfirmation)
            assertTrue("shizuku" in tool.spec.name)
        }
    }

    @Test
    fun `unavailable shell fails before any privileged op`() {
        val shell = RecordingShell(available = false)
        val result = ShizukuTool(shell, ShizukuToolKind.EXEC).execute(mapOf("executable" to "id"))
        assertIs<ToolResult.Failure>(result)
        assertEquals(null, shell.lastExec)
    }

    @Test
    fun `exec parses argv and timeout`() {
        val shell = RecordingShell()
        val result = ShizukuTool(shell, ShizukuToolKind.EXEC).execute(
            mapOf("executable" to "pm", "args" to "list packages", "timeoutMs" to "5000", "onBehalfOf" to "ai.victorious.filemanager"),
        )
        assertIs<ToolResult.Success>(result)
        assertEquals(listOf("pm", "list", "packages"), shell.lastExec)
        assertEquals(5_000L, shell.lastTimeout)
    }

    @Test
    fun `exec requires executable`() {
        val shell = RecordingShell()
        assertIs<ToolResult.Failure>(ShizukuTool(shell, ShizukuToolKind.EXEC).execute(emptyMap()))
        assertEquals(null, shell.lastExec)
    }

    @Test
    fun `device state ignores caller argv`() {
        val shell = RecordingShell()
        ShizukuTool(shell, ShizukuToolKind.DEVICE_STATE).execute(mapOf("executable" to "rm"))
        assertEquals(1, shell.deviceStateCalls)
        assertEquals(null, shell.lastExec)
    }

    @Test
    fun `pm grant forwards package and permission`() {
        val shell = RecordingShell()
        ShizukuTool(shell, ShizukuToolKind.PM_GRANT).execute(
            mapOf("package" to "ai.droidcommand.app", "permission" to "android.permission.INTERNET"),
        )
        assertEquals("ai.droidcommand.app" to "android.permission.INTERNET", shell.lastGrant)
    }

    @Test
    fun `non-zero exit and timeout become failures`() {
        val nonzero = RecordingShell(result = PrivilegedResult.Success(1, "", "denied", false))
        assertIs<ToolResult.Failure>(ShizukuTool(nonzero, ShizukuToolKind.EXEC).execute(mapOf("executable" to "id")))
        val timedOut = RecordingShell(result = PrivilegedResult.Success(143, "", "", true))
        assertIs<ToolResult.Failure>(ShizukuTool(timedOut, ShizukuToolKind.EXEC).execute(mapOf("executable" to "id")))
    }

    @Test
    fun `package info is read only, needs a package and passes only that name`() {
        val shell = RecordingShell()
        val tool = ShizukuTool(shell, ShizukuToolKind.PACKAGE_INFO)
        assertEquals("shizuku_read_package_info", tool.spec.name)
        assertEquals(SecurityLevel.SENSITIVE, tool.spec.securityLevel)
        assertTrue(tool.spec.requiresConfirmation)
        assertIs<ToolResult.Failure>(tool.execute(emptyMap()))
        assertEquals(null, shell.lastPackageInfo)
        assertIs<ToolResult.Success>(tool.execute(mapOf("package" to "ai.droidcommand.app")))
        assertEquals("ai.droidcommand.app", shell.lastPackageInfo)
        assertEquals(null, shell.lastExec)
        assertEquals(null, shell.lastGrant)
    }

    @Test
    fun `crash lines is read only, needs a package and passes only that name`() {
        val shell = RecordingShell()
        val tool = ShizukuTool(shell, ShizukuToolKind.CRASH_LINES)
        assertEquals("shizuku_read_crash_lines", tool.spec.name)
        assertTrue(tool.spec.requiresConfirmation)
        assertIs<ToolResult.Failure>(tool.execute(emptyMap()))
        assertEquals(null, shell.lastCrashLines)
        assertIs<ToolResult.Success>(tool.execute(mapOf("package" to "com.example.app")))
        assertEquals("com.example.app", shell.lastCrashLines)
        assertEquals(null, shell.lastExec)
    }

    @Test
    fun `apk install is remote only and reads only a file inside the staging folder`() {
        val staging = kotlin.io.path.createTempDirectory("stage").toFile()
        val outside = kotlin.io.path.createTempDirectory("outside").toFile()
        try {
            val sha = "a".repeat(64)
            val staged = java.io.File(staging, "req.apk").apply { writeBytes(byteArrayOf(0x50, 0x4B, 3, 4)) }
            val elsewhere = java.io.File(outside, "x.apk").apply { writeBytes(byteArrayOf(0x50, 0x4B, 3, 4)) }
            val shell = RecordingShell()
            val tool = ShizukuTool(shell, ShizukuToolKind.APK_INSTALL, staging)
            assertEquals("shizuku_install_apk", tool.spec.name)
            assertEquals(setOf(ai.droidcommand.agent.Initiator.REMOTE), tool.spec.requiredInitiator)
            assertTrue(tool.spec.requiresConfirmation)
            val good = mapOf("package" to "com.example.app", "sha256" to sha, "apk_path" to staged.path)
            // Missing or bad inputs never reach the shell.
            assertIs<ToolResult.Failure>(tool.execute(good - "apk_path"))
            assertIs<ToolResult.Failure>(tool.execute(good - "sha256"))
            assertIs<ToolResult.Failure>(tool.execute(good + ("sha256" to "A".repeat(64))))
            assertIs<ToolResult.Failure>(tool.execute(good + ("package" to "com.example.app; id")))
            assertIs<ToolResult.Failure>(tool.execute(good + ("apk_path" to elsewhere.path)))
            assertIs<ToolResult.Failure>(tool.execute(good + ("apk_path" to "${staging.path}/../${outside.name}/x.apk")))
            assertIs<ToolResult.Failure>(tool.execute(good + ("apk_path" to java.io.File(staging, "missing.apk").path)))
            assertEquals(null, shell.lastInstall)
            // Without a staging folder the kind refuses everything.
            assertIs<ToolResult.Failure>(ShizukuTool(shell, ShizukuToolKind.APK_INSTALL).execute(good))
            assertEquals(null, shell.lastInstall)
            // The staged file goes to the shell with the requested hash and package.
            assertIs<ToolResult.Success>(tool.execute(good))
            assertEquals(Triple(staged.canonicalFile, sha, "com.example.app"), shell.lastInstall)
            assertEquals(null, shell.lastExec)
        } finally {
            staging.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun `other kinds are not limited to remote callers`() {
        assertEquals(null, ShizukuTool(RecordingShell(), ShizukuToolKind.DEVICE_STATE).spec.requiredInitiator)
    }

    @Test
    fun `fixedPurpose never includes the arbitrary-command kind`() {
        val names = ShizukuTool.fixedPurpose(NullPrivilegedShell()).map { it.spec.name }
        assertEquals(
            listOf("shizuku_read_device_state", "shizuku_read_package_info", "shizuku_read_crash_lines", "shizuku_install_apk", "shizuku_pm_grant", "shizuku_grant_runtime_permission", "shizuku_revoke_runtime_permission"),
            names,
        )
    }

    @Test
    fun `runtime permission grant and revoke reach only pm grant and pm revoke with a friendly result`() {
        val grantShell = RecordingShell(result = PrivilegedResult.Success(0, "", "", false))
        val granted = ShizukuTool(grantShell, ShizukuToolKind.PERMISSION_GRANT)
            .execute(mapOf("package" to "com.example.app", "permission" to "android.permission.CAMERA"))
        assertEquals("Granted android.permission.CAMERA to com.example.app.", assertIs<ToolResult.Success>(granted).output)
        assertEquals("com.example.app" to "android.permission.CAMERA", grantShell.lastGrant)
        assertEquals(null, grantShell.lastRevoke)

        val revokeShell = RecordingShell(result = PrivilegedResult.Success(0, "", "", false))
        val revoked = ShizukuTool(revokeShell, ShizukuToolKind.PERMISSION_REVOKE)
            .execute(mapOf("package" to "com.example.app", "permission" to "android.permission.POST_NOTIFICATIONS"))
        assertEquals("Revoked android.permission.POST_NOTIFICATIONS from com.example.app.", assertIs<ToolResult.Success>(revoked).output)
        assertEquals("com.example.app" to "android.permission.POST_NOTIFICATIONS", revokeShell.lastRevoke)
        assertEquals(null, revokeShell.lastGrant)
    }

    @Test
    fun `runtime permission kinds refuse development permissions, bad names and missing inputs before the shell`() {
        listOf(ShizukuToolKind.PERMISSION_GRANT, ShizukuToolKind.PERMISSION_REVOKE).forEach { kind ->
            val shell = RecordingShell()
            val tool = ShizukuTool(shell, kind)
            listOf(
                mapOf("package" to "com.example.app", "permission" to "android.permission.WRITE_SECURE_SETTINGS"),
                mapOf("package" to "com.example.app", "permission" to "android.permission.READ_LOGS"),
                mapOf("package" to "com.example.app", "permission" to "android.permission.DUMP"),
                mapOf("package" to "com.example.app", "permission" to "CAMERA"),
                mapOf("package" to "com.example.app", "permission" to "android.permission.CAMERA; reboot"),
                mapOf("package" to "not a package", "permission" to "android.permission.CAMERA"),
                mapOf("package" to "com.example.app"),
                mapOf("permission" to "android.permission.CAMERA"),
            ).forEach { input -> assertIs<ToolResult.Failure>(tool.execute(input), "$kind $input") }
            assertEquals(null, shell.lastGrant)
            assertEquals(null, shell.lastRevoke)
        }
    }

    @Test
    fun `a failed pm revoke is reported as a failure`() {
        val shell = RecordingShell(result = PrivilegedResult.Success(255, "", "Unknown permission", false))
        val result = ShizukuTool(shell, ShizukuToolKind.PERMISSION_REVOKE)
            .execute(mapOf("package" to "com.example.app", "permission" to "android.permission.CAMERA"))
        assertTrue("Unknown permission" in assertIs<ToolResult.Failure>(result).reason)
    }

    @Test
    fun `the runtime permission list holds only android permission names`() {
        assertTrue(RuntimePermissions.ALLOWED.all { it.startsWith("android.permission.") && PrivilegedNames.isSafeAndroidName(it) })
        assertTrue("android.permission.WRITE_SECURE_SETTINGS" !in RuntimePermissions.ALLOWED)
        assertTrue("android.permission.INTERNET" !in RuntimePermissions.ALLOWED)
    }
}

package ai.droidcommand.shizuku

/**
 * Always-present [PrivilegedShell]. [isAvailable] is truthfully false;
 * every op fails explicitly rather than fabricating a privileged result.
 * Used by the CLI and by the app when Shizuku is missing, not running, or
 * permission was denied — the rest of the app keeps working.
 */
class NullPrivilegedShell : PrivilegedShell {
    override fun isAvailable(): Boolean = false

    override fun exec(argv: List<String>, timeoutMs: Long) =
        unavailable(argv.firstOrNull() ?: "(empty)")

    override fun readDeviceState() =
        PrivilegedResult.Failure("${ShizukuCopy.UNAVAILABLE_FAILURE} (NullPrivilegedShell)")

    override fun readPackageInfo(packageName: String) =
        unavailable("dumpsys package")

    override fun readCrashLines(packageName: String) =
        unavailable("logcat -b crash")

    override fun installApk(apk: java.io.File, expectedSha256: String, packageName: String) =
        unavailable("pm install")

    override fun pmGrant(packageName: String, permission: String) =
        unavailable("pm grant")

    override fun pmRevoke(packageName: String, permission: String) =
        unavailable("pm revoke")

    private fun unavailable(what: String) = PrivilegedResult.Failure(
        "Cannot run '$what' via Shizuku: ${ShizukuCopy.UNAVAILABLE_FAILURE} (NullPrivilegedShell)",
    )
}

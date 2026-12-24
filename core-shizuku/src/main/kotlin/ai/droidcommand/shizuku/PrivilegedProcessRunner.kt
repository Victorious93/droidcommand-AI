package ai.droidcommand.shizuku

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * argv [ProcessBuilder] used by the Shizuku UserService (and JVM tests).
 * Never logs stdout/stderr. Caps each stream so a hostile command cannot
 * fill memory. Callers must already have been approval-gated.
 */
object PrivilegedProcessRunner {
    const val MAX_OUTPUT_BYTES = 64 * 1024

    /** `dumpsys package <name>` prints resolver tables before the package block, so it gets more room. */
    const val PACKAGE_DUMP_MAX_BYTES = 1024 * 1024

    fun run(argv: List<String>, timeoutMs: Long, maxOutputBytes: Int = MAX_OUTPUT_BYTES): PrivilegedResult {
        if (argv.isEmpty()) {
            return PrivilegedResult.Failure("argv must contain at least one element (the executable)")
        }
        if (argv.any { it.contains('\u0000') }) {
            return PrivilegedResult.Failure("argv must not contain NUL bytes")
        }
        val timeout = timeoutMs.coerceIn(1_000L, 120_000L)
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val process = try {
            ProcessBuilder(argv).start()
        } catch (t: Throwable) {
            return PrivilegedResult.Failure("Failed to start '${argv.first()}'", t)
        }
        val cap = maxOutputBytes.coerceIn(1, PACKAGE_DUMP_MAX_BYTES)
        val outThread = drain(process.inputStream, stdout, cap)
        val errThread = drain(process.errorStream, stderr, MAX_OUTPUT_BYTES)
        return try {
            val finished = process.waitFor(timeout, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
                join(outThread, errThread)
                PrivilegedResult.Success(
                    exitCode = process.exitValueOr(143),
                    stdout = text(stdout),
                    stderr = text(stderr),
                    timedOut = true,
                )
            } else {
                join(outThread, errThread)
                PrivilegedResult.Success(
                    exitCode = process.exitValue(),
                    stdout = text(stdout),
                    stderr = text(stderr),
                    timedOut = false,
                )
            }
        } catch (t: Throwable) {
            process.destroyForcibly()
            PrivilegedResult.Failure("Privileged process failed", t)
        }
    }

    fun readDeviceState(): PrivilegedResult {
        val chunks = DEVICE_STATE_COMMANDS.map { argv ->
            val label = argv.joinToString(" ")
            when (val result = run(argv, 10_000)) {
                is PrivilegedResult.Failure -> "$label\nERROR ${result.reason}\n"
                is PrivilegedResult.Success -> {
                    val body = result.stdout.ifBlank { result.stderr }.trim()
                    "$label\n$body\n"
                }
            }
        }
        return PrivilegedResult.Success(
            exitCode = 0,
            stdout = chunks.joinToString("\n").trim(),
            stderr = "",
            timedOut = false,
        )
    }

    fun readPackageInfo(packageName: String): PrivilegedResult {
        if (!PrivilegedNames.isSafeAndroidName(packageName)) {
            return PrivilegedResult.Failure("Invalid package name")
        }
        val result = run(listOf("dumpsys", "package", packageName), 20_000, PACKAGE_DUMP_MAX_BYTES)
        if (result !is PrivilegedResult.Success) return result
        if (result.timedOut) return PrivilegedResult.Failure("Reading package info timed out")
        val summary = PackageInfoSummary.from(packageName, result.stdout)
        return when {
            summary != null -> PrivilegedResult.Success(0, summary, "", timedOut = false)
            result.stdout.toByteArray(Charsets.UTF_8).size >= PACKAGE_DUMP_MAX_BYTES ->
                PrivilegedResult.Failure("Package info was too long to read")
            result.exitCode != 0 -> PrivilegedResult.Failure("dumpsys exited with code ${result.exitCode}")
            else -> PrivilegedResult.Failure("Package $packageName is not installed")
        }
    }

    fun readCrashLines(packageName: String): PrivilegedResult {
        if (!PrivilegedNames.isSafeAndroidName(packageName)) {
            return PrivilegedResult.Failure("Invalid package name")
        }
        val result = run(listOf("logcat", "-b", "crash", "-d"), 20_000, PACKAGE_DUMP_MAX_BYTES)
        if (result !is PrivilegedResult.Success) return result
        if (result.timedOut) return PrivilegedResult.Failure("Reading the crash log timed out")
        if (result.exitCode != 0) return PrivilegedResult.Failure("logcat exited with code ${result.exitCode}")
        return PrivilegedResult.Success(0, CrashLogSummary.from(packageName, result.stdout), "", timedOut = false)
    }

    /** Where the user service stages an APK before `pm install`; the shell user can write here. */
    const val INSTALL_STAGING_DIR = "/data/local/tmp"

    /**
     * Runs inside the Shizuku user service. Copies [apk] (read from the app's file descriptor) to a private
     * staging file while hashing it, refuses a size, format or SHA-256 mismatch, then runs
     * `pm install <staged file>` and always deletes the staged copy.
     */
    fun installApk(
        apk: InputStream,
        expectedSha256: String,
        packageName: String,
        stagingDir: java.io.File = java.io.File(INSTALL_STAGING_DIR),
        maxBytes: Long = ApkInstallCheck.MAX_APK_BYTES,
        install: (List<String>) -> PrivilegedResult = { run(it, 180_000) },
    ): PrivilegedResult {
        if (!PrivilegedNames.isSafeAndroidName(packageName)) return PrivilegedResult.Failure("Invalid package name")
        if (!ApkInstallCheck.isSha256Hex(expectedSha256)) return PrivilegedResult.Failure("Invalid SHA-256")
        val staged = try {
            java.io.File.createTempFile("dca-install-", ".apk", stagingDir)
        } catch (t: Throwable) {
            return PrivilegedResult.Failure("Could not stage the APK", t)
        }
        try {
            staged.setReadable(false, false)
            staged.setReadable(true, true)
            when (val copy = ApkInstallCheck.copyHashing(apk, staged, maxBytes)) {
                is ApkInstallCheck.Copy.Refused -> return PrivilegedResult.Failure("${copy.reason}. Nothing was installed.")
                is ApkInstallCheck.Copy.Ok -> if (copy.sha256 != expectedSha256) {
                    return PrivilegedResult.Failure("The APK's SHA-256 does not match the one requested. Nothing was installed.")
                }
            }
            val result = install(listOf("pm", "install", staged.absolutePath))
            return when {
                result !is PrivilegedResult.Success -> result
                result.timedOut -> PrivilegedResult.Failure("pm install timed out; check the app list before trying again")
                result.exitCode == 0 && result.stdout.lineSequence().any { it.trim().equals("Success", ignoreCase = true) } ->
                    PrivilegedResult.Success(0, "Installed $packageName (SHA-256 $expectedSha256).", "", timedOut = false)
                else -> PrivilegedResult.Failure(
                    "pm install did not succeed: " + result.stderr.ifBlank { result.stdout }.trim().take(300).ifBlank { "exit code ${result.exitCode}" },
                )
            }
        } finally {
            staged.delete()
        }
    }

    fun pmGrant(packageName: String, permission: String): PrivilegedResult {
        if (!PrivilegedNames.isSafeAndroidName(packageName)) {
            return PrivilegedResult.Failure("Invalid package name")
        }
        if (!PrivilegedNames.isSafeAndroidName(permission)) {
            return PrivilegedResult.Failure("Invalid permission name")
        }
        return run(listOf("pm", "grant", packageName, permission), 15_000)
    }

    fun pmRevoke(packageName: String, permission: String): PrivilegedResult {
        if (!PrivilegedNames.isSafeAndroidName(packageName)) {
            return PrivilegedResult.Failure("Invalid package name")
        }
        if (!PrivilegedNames.isSafeAndroidName(permission)) {
            return PrivilegedResult.Failure("Invalid permission name")
        }
        return run(listOf("pm", "revoke", packageName, permission), 15_000)
    }

    private val DEVICE_STATE_COMMANDS = listOf(
        listOf("id"),
        listOf("getprop", "ro.build.version.release"),
        listOf("getprop", "ro.product.model"),
        listOf("getprop", "ro.product.device"),
    )

    private fun drain(stream: InputStream, sink: ByteArrayOutputStream, cap: Int): Thread =
        Thread({
            val buf = ByteArray(4096)
            while (true) {
                val n = try {
                    stream.read(buf)
                } catch (_: Throwable) {
                    break
                }
                if (n <= 0) break
                synchronized(sink) {
                    val room = cap - sink.size()
                    if (room > 0) sink.write(buf, 0, minOf(n, room))
                }
            }
        }, "shizuku-drain").apply {
            isDaemon = true
            start()
        }

    private fun join(vararg threads: Thread) {
        threads.forEach { it.join(2_000) }
    }

    private fun text(bytes: ByteArrayOutputStream): String =
        synchronized(bytes) { String(bytes.toByteArray(), Charsets.UTF_8) }

    private fun Process.exitValueOr(fallback: Int): Int = try {
        exitValue()
    } catch (_: IllegalThreadStateException) {
        fallback
    }
}

package ai.droidcommand.app.shizuku

import ai.droidcommand.shizuku.PrivilegedProcessRunner
import ai.droidcommand.shizuku.PrivilegedResult
import ai.droidcommand.shizuku.PrivilegedResultCodec
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Shizuku/Sui UserService — runs as the privileged user (ADB shell or Sui
 * root) in a separate process. Fleet apps should copy this class with their
 * own package. All work is on a background executor, never the main thread.
 *
 * Does not log command output. Does not confirm: the app process must have
 * already passed `SecureToolExecutor` / `ApprovalPrompt` before binding and
 * calling into this service.
 */
class PrivilegedUserService @Keep constructor() : IPrivilegedShell.Stub() {
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "dca-privileged").apply { isDaemon = true }
    }

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) : this()

    override fun destroy() {
        worker.shutdownNow()
        System.exit(0)
    }

    override fun exec(argv: Array<String>, timeoutMs: Long): String = onWorker(timeoutMs) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.run(argv.toList(), timeoutMs))
    }

    override fun readDeviceState(): String = onWorker(30_000) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.readDeviceState())
    }

    override fun readPackageInfo(packageName: String): String = onWorker(25_000) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.readPackageInfo(packageName))
    }

    override fun readCrashLines(packageName: String): String = onWorker(25_000) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.readCrashLines(packageName))
    }

    override fun installApk(apk: ParcelFileDescriptor, expectedSha256: String, packageName: String): String = onWorker(200_000) {
        ParcelFileDescriptor.AutoCloseInputStream(apk).use { input ->
            PrivilegedResultCodec.encode(PrivilegedProcessRunner.installApk(input, expectedSha256, packageName))
        }
    }

    override fun pmGrant(packageName: String, permission: String): String = onWorker(20_000) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.pmGrant(packageName, permission))
    }

    override fun pmRevoke(packageName: String, permission: String): String = onWorker(20_000) {
        PrivilegedResultCodec.encode(PrivilegedProcessRunner.pmRevoke(packageName, permission))
    }

    override fun setDisplayPower(on: Boolean): String = onWorker(15_000) {
        PrivilegedResultCodec.encode(DisplayPower.set(on))
    }

    private fun onWorker(timeoutMs: Long, block: () -> String): String {
        return try {
            worker.submit(block).get(timeoutMs.coerceAtLeast(1_000L) + 5_000L, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            PrivilegedResultCodec.encode(PrivilegedResult.Failure("Privileged user service failed", t))
        }
    }
}

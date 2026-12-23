package ai.droidcommand.app.companionexec

import ai.droidcommand.shizuku.ApkInstallCheck
import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * The one folder `shizuku_install_apk` reads from. DroidCommand fills it only from the owner's own file pick on the
 * COMPANION_EXEC consent screen, and empties it when that screen closes. Logic other than [dir] is pure, so it is
 * tested on the JVM.
 */
object ExecApkStaging {
    fun dir(context: Context): File = File(context.noBackupFilesDir, "exec-apk")

    /** What the consent screen knows about the owner's pick. Allow is enabled only for [Ready]. */
    sealed class Pick {
        data object None : Pick()

        data object Checking : Pick()

        data class Ready(val file: File, val sha256: String, val packageName: String, val bytes: Long) : Pick()

        data class Refused(val reason: String) : Pick()
    }

    /** Removes every staged file. Called before a new pick and when the consent screen ends. */
    fun clear(dir: File) {
        dir.listFiles()?.forEach { it.delete() }
    }

    /**
     * Copies the picked file into [dir] while hashing it, then checks the hash and the package name read from the copy
     * ([packageNameOf], which the app answers with PackageManager) against the request. Anything else is [Pick.Refused]
     * and leaves no staged file.
     */
    fun stage(
        input: InputStream,
        dir: File,
        expectedSha256: String,
        expectedPackage: String,
        packageNameOf: (File) -> String?,
        maxBytes: Long = ApkInstallCheck.MAX_APK_BYTES,
    ): Pick {
        if (!dir.isDirectory && !dir.mkdirs()) return Pick.Refused("Could not prepare the staging folder")
        clear(dir)
        val target = File.createTempFile("pick-", ".apk", dir)
        val copy = ApkInstallCheck.copyHashing(input, target, maxBytes)
        if (copy is ApkInstallCheck.Copy.Refused) {
            target.delete()
            return Pick.Refused(copy.reason)
        }
        copy as ApkInstallCheck.Copy.Ok
        if (copy.sha256 != expectedSha256) {
            target.delete()
            return Pick.Refused("This file's SHA-256 is ${copy.sha256}, not the ${expectedSha256} that was asked for")
        }
        val pkg = runCatching { packageNameOf(target) }.getOrNull()
        if (pkg != expectedPackage) {
            target.delete()
            return Pick.Refused(if (pkg == null) "Android could not read this APK" else "This APK is $pkg, not $expectedPackage")
        }
        return Pick.Ready(target, copy.sha256, pkg, copy.bytes)
    }
}

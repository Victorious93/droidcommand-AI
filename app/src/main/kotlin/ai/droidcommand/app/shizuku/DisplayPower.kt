package ai.droidcommand.app.shizuku

import ai.droidcommand.shizuku.PrivilegedProcessRunner
import ai.droidcommand.shizuku.PrivilegedResult
import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder

/**
 * Turns the display panel off or on while the phone stays awake. Runs only inside [PrivilegedUserService] (shell or
 * root), because an ordinary app may not do this.
 *
 * - Android 15 and newer: `cmd display power-off 0` / `power-on 0`.
 * - Android 9 to 14, or if that command fails: the hidden display power call that scrcpy documents (Android 14 moved
 *   it into `DisplayControl` in services.jar). No scrcpy source is copied.
 *
 * Never run on a phone or emulator by this repository; compiled only. Vendors may behave differently.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi")
internal object DisplayPower {
    private const val MODE_OFF = 0
    private const val MODE_NORMAL = 2
    private const val COMMAND_TIMEOUT_MS = 10_000L
    private const val ANDROID_15 = 35

    fun set(on: Boolean): PrivilegedResult {
        if (Build.VERSION.SDK_INT >= ANDROID_15) {
            val command = listOf("/system/bin/cmd", "display", if (on) "power-on" else "power-off", "0")
            val result = PrivilegedProcessRunner.run(command, COMMAND_TIMEOUT_MS)
            if (result is PrivilegedResult.Success && result.exitCode == 0 && !result.timedOut) return result
        }
        return try {
            val surfaceControl = Class.forName("android.view.SurfaceControl")
            val setMode = surfaceControl.getMethod("setDisplayPowerMode", IBinder::class.java, Int::class.javaPrimitiveType)
            val tokens = displayTokens(surfaceControl)
            check(tokens.isNotEmpty()) { "no display" }
            tokens.forEach { setMode.invoke(null, it, if (on) MODE_NORMAL else MODE_OFF) }
            PrivilegedResult.Success(0, "", "", false)
        } catch (t: Throwable) {
            PrivilegedResult.Failure("This Android version did not let the panel be switched", t)
        }
    }

    private fun displayTokens(surfaceControl: Class<*>): List<IBinder> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            val control = displayControl
            val ids = control.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            val token = control.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
            ids.toList().mapNotNull { token.invoke(null, it) as IBinder? }
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            listOfNotNull(surfaceControl.getMethod("getInternalDisplayToken").invoke(null) as IBinder?)
        else ->
            listOfNotNull(
                surfaceControl.getMethod("getBuiltInDisplay", Int::class.javaPrimitiveType).invoke(null, 0) as IBinder?,
            )
    }

    /** Loaded once: a class loader over services.jar, plus the native library its methods need. */
    private val displayControl: Class<*> by lazy {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader",
            String::class.java,
            String::class.java,
            String::class.java,
            ClassLoader::class.java,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            String::class.java,
        )
        val loader = create.invoke(
            null,
            "/system/framework/services.jar",
            null,
            null,
            ClassLoader.getSystemClassLoader(),
            Build.VERSION.SDK_INT,
            true,
            null,
        ) as ClassLoader
        val control = loader.loadClass("com.android.server.display.DisplayControl")
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), control, "android_servers")
        control
    }
}

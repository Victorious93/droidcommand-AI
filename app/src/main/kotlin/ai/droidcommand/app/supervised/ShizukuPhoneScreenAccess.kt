package ai.droidcommand.app.supervised

import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.ScrollDirection
import ai.droidcommand.screen.supervised.SupervisedLimits
import ai.droidcommand.screen.supervised.UiDumpParser
import ai.droidcommand.shizuku.PrivilegedResult
import ai.droidcommand.shizuku.PrivilegedShell
import android.content.Context
import android.view.ViewConfiguration

/**
 * Reads this phone's screen and injects one approved step through Shizuku
 * (the same privileged shell the System Toolbox uses). This is not Chat UI
 * actions and does not flip that safety gate.
 */
class ShizukuPhoneScreenAccess(
    private val context: Context,
    private val shell: PrivilegedShell,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : PhoneScreenAccess {
    override fun isAvailable(): Boolean = shell.isAvailable()

    override fun unavailableMessage(): String = SupervisedLimits.UNAVAILABLE_MESSAGE

    override fun capture(): CaptureResult {
        if (!isAvailable()) return CaptureResult.Failed(unavailableMessage())
        return runCatching {
            val dumpPath = "/data/local/tmp/dca-supervised-ui.xml"
            val dump = exec(listOf("/system/bin/uiautomator", "dump", dumpPath), SupervisedLimits.STEP_TIMEOUT_MS)
            if (dump is PrivilegedResult.Failure) {
                return CaptureResult.Failed("Could not read the screen: ${dump.reason}")
            }
            if (dump is PrivilegedResult.Success && (dump.exitCode != 0 || dump.timedOut)) {
                return CaptureResult.Failed("Could not read the screen (uiautomator dump failed).")
            }
            val xml = when (val cat = exec(listOf("/system/bin/cat", dumpPath), 10_000L)) {
                is PrivilegedResult.Failure -> return CaptureResult.Failed("Could not read the screen dump: ${cat.reason}")
                is PrivilegedResult.Success -> cat.stdout
            }
            if (xml.isBlank()) return CaptureResult.Failed("The screen dump was empty.")
            CaptureResult.Ok(UiDumpParser.parse(xml, nowMs()))
        }.getOrElse { CaptureResult.Failed("Could not read the screen: ${it.message ?: it.javaClass.simpleName}") }
    }

    override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
        if (!isAvailable()) return PerformResult.Failed(unavailableMessage())
        val argv = argvFor(action) ?: return PerformResult.Failed("That step cannot be run.")
        return when (val result = exec(argv, timeoutMs)) {
            is PrivilegedResult.Failure -> PerformResult.Failed(result.reason)
            is PrivilegedResult.Success -> {
                if (result.timedOut) return PerformResult.Failed("The step timed out.")
                if (result.exitCode != 0) {
                    val err = (result.stderr + " " + result.stdout).trim()
                    return PerformResult.Failed(err.ifBlank { "The step failed (exit ${result.exitCode})." })
                }
                PerformResult.Ok(action.auditSummary())
            }
        }
    }

    private fun argvFor(action: PhoneAction): List<String>? = when (action) {
        is PhoneAction.Tap -> {
            val x = action.x.toString()
            val y = action.y.toString()
            if (action.longPress) {
                listOf("/system/bin/input", "swipe", x, y, x, y, (ViewConfiguration.getLongPressTimeout() + 150).toString())
            } else {
                listOf("/system/bin/input", "tap", x, y)
            }
        }
        is PhoneAction.WaitForElement -> null
        is PhoneAction.Swipe -> {
            val metrics = context.resources.displayMetrics
            val coords = action.path(metrics.widthPixels, metrics.heightPixels)
            listOf("/system/bin/input", "swipe") + coords.map { it.toString() } + "300"
        }
        is PhoneAction.Type -> listOf("/system/bin/input", "text", encode(action.text))
        is PhoneAction.Scroll -> swipe(action.direction)
        is PhoneAction.Back -> listOf("/system/bin/input", "keyevent", "4")
        is PhoneAction.Home -> listOf("/system/bin/input", "keyevent", "3")
        is PhoneAction.OpenApp -> listOf(
            "/system/bin/monkey", "-p", action.packageName, "-c", "android.intent.category.LAUNCHER", "1",
        )
        is PhoneAction.Done, is PhoneAction.HandBack -> null
    }

    private fun swipe(direction: ScrollDirection): List<String> {
        val (x1, y1, x2, y2) = when (direction) {
            ScrollDirection.DOWN -> listOf(540, 1400, 540, 500)
            ScrollDirection.UP -> listOf(540, 500, 540, 1400)
            ScrollDirection.LEFT -> listOf(200, 960, 880, 960)
            ScrollDirection.RIGHT -> listOf(880, 960, 200, 960)
        }
        return listOf("/system/bin/input", "swipe", x1.toString(), y1.toString(), x2.toString(), y2.toString(), "300")
    }

    private fun exec(argv: List<String>, timeoutMs: Long): PrivilegedResult = try {
        shell.exec(argv, timeoutMs)
    } catch (t: Throwable) {
        PrivilegedResult.Failure("Shizuku command failed: ${t.message ?: t.javaClass.simpleName}", t)
    }

    private fun encode(text: String): String = text.replace(" ", "%s").replace("\n", " ").replace("\t", " ")
}

package ai.droidcommand.app.supervised

import ai.droidcommand.screen.supervised.A11yNodeSnapshot
import ai.droidcommand.screen.supervised.AccessibilityTreeXml
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.ScrollGesture
import ai.droidcommand.screen.supervised.SupervisedLimits
import ai.droidcommand.screen.supervised.UiDumpParser
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Reads this phone's screen and performs one approved step through
 * [DcaAccessibilityService], so supervised control works without Shizuku or ADB.
 *
 * Same contract as [ShizukuPhoneScreenAccess]: nothing here decides what to do.
 * [ai.droidcommand.screen.supervised.SupervisedRun] decides, and only after the
 * owner taps Approve. Password text is never copied out of the tree
 * ([AccessibilityTreeXml]), and typing into a password box is refused here as a
 * second line behind the hand-back rules.
 */
class AccessibilityPhoneScreenAccess(
    private val context: Context,
    private val service: () -> AccessibilityService? = { DcaAccessibilityService.current },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : PhoneScreenAccess {
    override fun isAvailable(): Boolean = service() != null

    override fun unavailableMessage(): String = SupervisedLimits.UNAVAILABLE_MESSAGE

    override fun capture(): CaptureResult {
        val svc = service() ?: return CaptureResult.Failed(unavailableMessage())
        return runCatching {
            val root = svc.rootInActiveWindow
                ?: return CaptureResult.Failed("Could not read the screen: no app window is active. Nothing was tapped.")
            val snapshot = try {
                snapshot(root, depth = 0)
            } finally {
                recycle(root)
            }
            val xml = AccessibilityTreeXml.toXml(snapshot)
            CaptureResult.Ok(UiDumpParser.parse(xml, nowMs(), screenshot(svc, "before")))
        }.getOrElse { CaptureResult.Failed("Could not read the screen: ${it.message ?: it.javaClass.simpleName}") }
    }

    override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
        val svc = service() ?: return PerformResult.Failed(unavailableMessage())
        val outcome = runCatching { execute(svc, action, timeoutMs) }
            .getOrElse { PerformResult.Failed("The step failed: ${it.message ?: it.javaClass.simpleName}") }
        if (outcome !is PerformResult.Ok) return outcome
        // Let the target app draw before the "after" picture.
        SystemClock.sleep(SETTLE_MS)
        return PerformResult.Ok(action.summary(), screenshot(svc, "after"))
    }

    private fun execute(svc: AccessibilityService, action: PhoneAction, timeoutMs: Long): PerformResult = when (action) {
        is PhoneAction.Tap -> {
            if (action.x < 0 || action.y < 0) {
                PerformResult.Failed("That tap is off the screen. Nothing was tapped.")
            } else {
                gesture(svc, action.x, action.y, action.x, action.y, TAP_MS, timeoutMs)
            }
        }
        is PhoneAction.Scroll -> {
            val metrics = svc.resources.displayMetrics
            val p = ScrollGesture.path(action.direction, metrics.widthPixels, metrics.heightPixels)
            gesture(svc, p[0], p[1], p[2], p[3], SWIPE_MS, timeoutMs)
        }
        is PhoneAction.Back -> global(svc, AccessibilityService.GLOBAL_ACTION_BACK, "Back")
        is PhoneAction.Home -> global(svc, AccessibilityService.GLOBAL_ACTION_HOME, "Home")
        is PhoneAction.Type -> type(svc, action.text)
        is PhoneAction.OpenApp -> openApp(svc, action.packageName, timeoutMs)
        is PhoneAction.Done, is PhoneAction.HandBack -> PerformResult.Failed("That step cannot be run.")
    }

    private fun gesture(svc: AccessibilityService, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long, timeoutMs: Long): PerformResult {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            if (x1 != x2 || y1 != y2) lineTo(x2.toFloat(), y2.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val done = CountDownLatch(1)
        var completed = false
        val accepted = svc.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed = true
                    done.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    done.countDown()
                }
            },
            null,
        )
        if (!accepted) return PerformResult.Failed("Android refused the gesture. Nothing was tapped.")
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) return PerformResult.Failed("The step timed out.")
        return if (completed) PerformResult.Ok("gesture") else PerformResult.Failed("Android cancelled the gesture.")
    }

    private fun global(svc: AccessibilityService, globalAction: Int, name: String): PerformResult =
        if (svc.performGlobalAction(globalAction)) PerformResult.Ok(name) else PerformResult.Failed("Android refused $name.")

    private fun type(svc: AccessibilityService, text: String): PerformResult {
        if (text.length > SupervisedLimits.MAX_TYPE_CHARS) return PerformResult.Failed("That text is too long. Nothing was typed.")
        val field = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return PerformResult.Failed("No text box is selected. Tap the box first, then type.")
        try {
            if (field.isPassword) return PerformResult.Failed("That is a password box. Nothing was typed.")
            if (!field.isEditable) return PerformResult.Failed("The selected item is not a text box. Nothing was typed.")
            val existing = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, existing + text)
            }
            return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                PerformResult.Ok("typed")
            } else {
                PerformResult.Failed("The text box refused the text.")
            }
        } finally {
            recycle(field)
        }
    }

    private fun openApp(svc: AccessibilityService, packageName: String, timeoutMs: Long): PerformResult {
        // On Android 11+ getLaunchIntentForPackage only sees packages named in <queries>, which deliberately lists
        // fleet apps only. Starting the package's launcher activity needs no visibility, so fall back to that.
        val intent = svc.packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            svc.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return PerformResult.Failed("Could not open $packageName: it is not installed or has no launcher screen.")
        }
        // Android holds back an app's activity starts for about five seconds after Home is pressed (the "app switch"
        // delay), so the app can appear late. Report success only once it is really in front.
        val deadline = SystemClock.uptimeMillis() + minOf(timeoutMs, OPEN_APP_WAIT_MS)
        while (SystemClock.uptimeMillis() < deadline) {
            if (activePackage(svc) == packageName) return PerformResult.Ok("opened")
            SystemClock.sleep(POLL_MS)
        }
        return if (activePackage(svc) == packageName) {
            PerformResult.Ok("opened")
        } else {
            PerformResult.Failed("Asked Android to open $packageName, but it did not come to the front.")
        }
    }

    private fun activePackage(svc: AccessibilityService): String? {
        val root = svc.rootInActiveWindow ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            recycle(root)
        }
    }

    private fun snapshot(node: AccessibilityNodeInfo, depth: Int): A11yNodeSnapshot {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val children = if (depth + 1 >= AccessibilityTreeXml.MAX_DEPTH) {
            emptyList()
        } else {
            (0 until node.childCount).mapNotNull { i ->
                val child = node.getChild(i) ?: return@mapNotNull null
                try {
                    snapshot(child, depth + 1)
                } finally {
                    recycle(child)
                }
            }
        }
        return A11yNodeSnapshot(
            // Never copy a password box's text, even masked.
            text = if (node.isPassword) "" else node.text?.toString().orEmpty(),
            contentDescription = if (node.isPassword) "" else node.contentDescription?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            resourceId = node.viewIdResourceName.orEmpty(),
            packageName = node.packageName?.toString().orEmpty(),
            password = node.isPassword,
            clickable = node.isClickable,
            focusable = node.isFocusable,
            scrollable = node.isScrollable,
            left = bounds.left,
            top = bounds.top,
            right = bounds.right,
            bottom = bounds.bottom,
            children = children,
        )
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        // A no-op from Android 13; still returns the node to the pool on older versions.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) runCatching { node.recycle() }
    }

    /** A picture for the step log. Android 11+ only; older phones log the step without one. */
    private fun screenshot(svc: AccessibilityService, tag: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val first = takeScreenshot(svc)
            val shot = if (first.errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                // Android allows about one screenshot a second; wait once and retry.
                SystemClock.sleep(SCREENSHOT_RETRY_MS)
                takeScreenshot(svc)
            } else {
                first
            }
            val bitmap = shot.bitmap ?: return null
            val dir = context.getExternalFilesDir("supervised") ?: File(context.filesDir, "supervised")
            if (!dir.exists() && !dir.mkdirs()) return null
            val file = File(dir, "$tag-${nowMs()}.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            if (file.isFile) file.absolutePath else null
        }.getOrNull()
    }

    private class Shot(val bitmap: Bitmap?, val errorCode: Int)

    private fun takeScreenshot(svc: AccessibilityService): Shot {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Shot(null, -1)
        val done = CountDownLatch(1)
        var result: Shot = Shot(null, -1)
        svc.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            screenshotExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    try {
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        result = Shot(hardware?.copy(Bitmap.Config.ARGB_8888, false), 0)
                        hardware?.recycle()
                    } finally {
                        buffer.close()
                        done.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    result = Shot(null, errorCode)
                    done.countDown()
                }
            },
        )
        done.await(SCREENSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return result
    }

    private companion object {
        const val TAP_MS = 60L
        const val SWIPE_MS = 300L
        const val SETTLE_MS = 400L
        const val OPEN_APP_WAIT_MS = 9_000L
        const val POLL_MS = 250L
        const val SCREENSHOT_RETRY_MS = 1_100L
        const val SCREENSHOT_TIMEOUT_MS = 5_000L
        val screenshotExecutor = Executors.newSingleThreadExecutor()
    }
}

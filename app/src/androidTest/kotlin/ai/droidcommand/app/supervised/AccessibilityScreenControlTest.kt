package ai.droidcommand.app.supervised

import ai.droidcommand.app.MainActivity
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.ScrollDirection
import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drives the accessibility backend of supervised phone control on a real Android runtime (the CI emulator):
 * the owner's Settings → Accessibility switch is simulated with the shell's `settings put secure`, then the test reads
 * this app's own screen, scrolls with a dispatched gesture, presses Home, and reads the launcher.
 *
 * It calls [AccessibilityPhoneScreenAccess] directly, so it checks the I/O layer only; the approval gate is
 * SupervisedRun's job and is covered on the JVM. It runs in its own instrumentation process (emulator-smoke.sh step 1b)
 * because a UiAutomation connected with default flags elsewhere would suppress accessibility services for the process.
 * The previous accessibility setting is put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityScreenControlTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }
    private val component = "${instrumentation.targetContext.packageName}/${DcaAccessibilityService::class.java.name}"
    private var previousServices = ""
    private var previousEnabled = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }.trim()

    private fun waitFor(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return true
            SystemClock.sleep(250)
        }
        return check()
    }

    @Before
    fun turnOnScreenControl() {
        previousServices = shell("settings get secure enabled_accessibility_services")
        previousEnabled = shell("settings get secure accessibility_enabled")
        shell("settings put secure enabled_accessibility_services $component")
        shell("settings put secure accessibility_enabled 1")
        assertTrue(
            "Android never connected DroidCommand screen control after it was turned on",
            waitFor(20_000) { DcaAccessibilityService.current != null },
        )
    }

    @After
    fun putSettingBack() {
        if (previousServices.isBlank() || previousServices == "null") {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $previousServices")
        }
        if (previousEnabled.isBlank() || previousEnabled == "null") {
            shell("settings delete secure accessibility_enabled")
        } else {
            shell("settings put secure accessibility_enabled $previousEnabled")
        }
    }

    private fun captureUntil(access: AccessibilityPhoneScreenAccess, timeoutMs: Long, wanted: (ScreenObservation) -> Boolean): ScreenObservation? {
        var last: ScreenObservation? = null
        waitFor(timeoutMs) {
            when (val result = access.capture()) {
                is CaptureResult.Ok -> {
                    last = result.observation
                    wanted(result.observation)
                }
                is CaptureResult.Failed -> {
                    Log.w(TAG, "capture failed: ${result.reason}")
                    false
                }
            }
        }
        return last?.takeIf(wanted)
    }

    @Test
    fun readsTheScreenScrollsAndGoesHomeWithoutShizuku() {
        val ownPackage = instrumentation.targetContext.packageName
        val access = AccessibilityPhoneScreenAccess(instrumentation.targetContext)
        assertTrue(access.isAvailable())
        ActivityScenario.launch(MainActivity::class.java).use {
            val own = captureUntil(access, 15_000) { it.packageName == ownPackage && it.elements.isNotEmpty() }
            assertNotNull("never read this app's own screen through the accessibility service", own)
            Log.i(TAG, "read ${own!!.elements.size} labelled elements from $ownPackage")
            assertTrue("a password field's text reached the model", own.elements.none { it.password && it.text.isNotEmpty() })

            val scroll = access.perform(PhoneAction.Scroll(ScrollDirection.DOWN, "instrumented test"))
            assertTrue("scroll gesture failed: $scroll", scroll is PerformResult.Ok)

            val home = access.perform(PhoneAction.Home("instrumented test"))
            assertTrue("Home failed: $home", home is PerformResult.Ok)

            val launcher = captureUntil(access, 15_000) { it.packageName.isNotBlank() && it.packageName != ownPackage }
            assertNotNull("after Home the active window was still this app", launcher)
            Log.i(TAG, "after Home the active window is ${launcher!!.packageName} with ${launcher.elements.size} elements")
        }
    }

    private companion object {
        const val TAG = "A11YCONTROL"
    }
}

package ai.droidcommand.app.fleet

import ai.droidcommand.fleet.worker.LiveFeatures
import ai.droidcommand.fleet.worker.LiveProtocol
import ai.droidcommand.fleet.worker.TerminalRelay
import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern

/**
 * The live fleet path from DroidCommand AI to the real VictorSuite app, on the CI emulator (emulator-smoke.sh step 4):
 * the fleet worker's [LiveFeatures] receives a coordinator `terminal_open` one-shot, hands it to [VictorSuiteBrokerClient],
 * which binds VictorSuite's exported IShellBroker; VictorSuite shows its own approval screen; the command runs inside
 * VictorSuite; output and the exit status come back through the relay.
 *
 * What is real: both APKs (VictorSuite is built from a pinned commit by android-emulator.yml), the AIDL binder, VictorSuite's
 * caller pinning (package + signing certificate), its owner switch, its approval screen and its executor. What is simulated:
 * the VictorLinux coordinator (a [TerminalRelay] in this test) and the owner's taps (UiAutomator). The settings screen is opened
 * by emulator-smoke.sh with a root `adb shell am start` because it is not exported; on a phone the owner opens it from
 * VictorSuite's drawer.
 *
 * Runs only with `-e victorsuite_live 1`, because it needs VictorSuite installed and its Remote shell access screen open.
 */
@RunWith(AndroidJUnit4::class)
class VictorSuiteLiveShellTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val automation: UiAutomation get() = instrumentation.uiAutomation
    private val dev = "ci-emulator-phone"
    private val desktop = "victorlinux:ci@emulator"

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }.trim()

    private fun waitFor(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return true
            SystemClock.sleep(200)
        }
        return check()
    }

    /** A stand-in for the VictorLinux coordinator: records statuses and output, acknowledges every chunk, sends no input. */
    private class FakeCoordinator {
        val statuses = CopyOnWriteArrayList<JsonObject>()
        val output = StringBuffer()
        val exits = CopyOnWriteArrayList<Int>()
        val relayCalls = CopyOnWriteArrayList<String>()
        private var acked = 0L

        val relay = TerminalRelay { sid, body ->
            relayCalls += sid
            val chunks = (body["chunks"] as? JsonArray).orEmpty()
            for (c in chunks) {
                val o = c as JsonObject
                val seq = (o["seq"] as JsonPrimitive).content.toLong()
                if (seq <= acked) continue
                acked = seq
                when ((o["kind"] as JsonPrimitive).content) {
                    "data" -> output.append(String(Base64.getDecoder().decode((o["data"] as JsonPrimitive).content)))
                    "exit" -> exits += (o["status"] as JsonPrimitive).content.toInt()
                }
            }
            if (chunks.isEmpty()) SystemClock.sleep(100)
            buildJsonObject {
                put("state", "open")
                put("ack", acked)
                put("chunks", JsonArray(emptyList()))
            }
        }

        fun states(sid: String) = statuses.filter { (it["session_id"] as JsonPrimitive).content == sid }.map { (it["state"] as JsonPrimitive).content }
        fun last(sid: String) = statuses.last { (it["session_id"] as JsonPrimitive).content == sid }
    }

    private fun terminalOpen(sid: String, command: String): JsonObject {
        val nonce = "n-$sid"
        return buildJsonObject {
            put("session_id", sid)
            put("desktop", desktop)
            put("mode", "oneshot")
            put("privilege", "user")
            put("command", command)
            put("cols", 80)
            put("rows", 24)
            put("nonce", nonce)
            put("expires_ms", System.currentTimeMillis() + 120_000)
            put("binding", LiveProtocol.terminalBindingHash(sid, dev, desktop, "user", "oneshot", command, nonce))
        }
    }

    private fun worker(coordinator: FakeCoordinator, broker: VictorSuiteBrokerClient) =
        LiveFeatures({ dev }, broker, null, coordinator.relay, { type, payload -> if (type == "terminal_status") coordinator.statuses += payload })

    /** What is on screen, for failure messages: the foreground package and the visible texts. */
    private fun screen(): String =
        "package=${device.currentPackageName} texts=" +
            device.findObjects(By.text(Pattern.compile(".+"))).mapNotNull { runCatching { it.text }.getOrNull() }.take(30)

    // A Switch's accessibility text carries its state ("... OFF") and buttons are upper-cased by the theme.
    private val ownerSwitch get() = By.text(Pattern.compile("(?i)allow remote shell requests.*"))

    private fun button(label: String) = By.text(Pattern.compile("(?i)" + Pattern.quote(label)))

    /** Taps [selector], scrolling the screen down first if the control is below the fold (VictorSuite's screens are ScrollViews). */
    private fun tap(selector: BySelector, what: String) {
        val target = device.wait(Until.findObject(selector), 5_000)
            ?: device.findObject(By.scrollable(true))?.scrollUntil(Direction.DOWN, Until.findObject(selector))
        assertNotNull("$what is not on screen. On screen: ${screen()}", target)
        target!!.click()
    }

    @Test
    fun oneShotRunsInsideVictorSuiteOnlyAfterTheOwnersAllow() {
        assumeTrue("needs -e victorsuite_live 1 (VictorSuite installed, adbd as root)", InstrumentationRegistry.getArguments().getString("victorsuite_live") == "1")
        val termuxUid = context.packageManager.getApplicationInfo(VICTORSUITE, 0).uid
        val broker = VictorSuiteBrokerClient(context)
        try {
            // 1. Before the owner does anything: the broker answers, but refuses, and nothing is shown or run.
            val before = broker.status()
            assertTrue("VictorSuite's broker must be reachable but not ready yet: $before", before.state != "ready" && before.state != "not_installed" && before.state != "version_outdated")
            val early = FakeCoordinator()
            worker(early, broker).onInbound("terminal_open", terminalOpen("ci-untrusted", "echo should-not-run"))
            assertEquals(listOf("failed"), early.states("ci-untrusted"))
            assertTrue(early.output.isEmpty() && early.relayCalls.isEmpty())

            // 2. The owner turns remote shell access on and trusts DroidCommand AI in VictorSuite's own screen.
            // emulator-smoke.sh opens the screen with a root `adb shell am start` before this test starts: the screen is not
            // exported, and this process's own shell commands do not run as root. A local run can open it by hand.
            if (!device.wait(Until.hasObject(ownerSwitch), 10_000)) shell("am start -n $VICTORSUITE/$SETTINGS_ACTIVITY")
            assertTrue(
                "VictorSuite's Remote shell access screen is not showing (emulator-smoke.sh opens it as root). On screen: ${screen()}",
                device.wait(Until.hasObject(ownerSwitch), 20_000),
            )
            tap(ownerSwitch, "the Allow remote shell requests switch")
            assertTrue(waitFor(5_000) { device.findObject(ownerSwitch)?.isChecked == true })
            tap(By.text(Pattern.compile("(?i)trust an installed app.*")), "Trust an installed app")
            assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText")), 10_000))
            device.findObject(By.clazz("android.widget.EditText")).text = context.packageName
            tap(button("Next"), "Next")
            assertTrue("VictorSuite's trust confirmation must show the certificate. On screen: ${screen()}", device.wait(Until.hasObject(By.textContains("Signing certificate")), 10_000))
            tap(button("Trust"), "Trust")
            assertTrue(device.wait(Until.hasObject(By.textContains(context.packageName)), 10_000))
            device.pressHome()
            assertTrue("broker must report ready after the owner's grant: ${broker.status()}", waitFor(10_000) { broker.status().state == "ready" })

            // 3. A one-shot from the desktop: VictorSuite asks the owner; Allow runs it inside VictorSuite.
            val allowed = FakeCoordinator()
            // Full path: on the emulator VictorSuite's Termux packages are not installed, so its PATH ($PREFIX/bin) is empty.
            val command = "echo dca-live-ok uid=\$(/system/bin/id -u)"
            worker(allowed, broker).onInbound("terminal_open", terminalOpen("ci-allow", command))
            assertEquals(listOf("awaiting_approval"), allowed.states("ci-allow"))
            assertTrue("VictorSuite's approval screen must appear. On screen: ${screen()}", device.wait(Until.hasObject(By.text("Allow a shell on this phone?")), 20_000))
            assertNotNull("the approval screen must show the exact command", device.findObject(By.text(command)))
            assertTrue("nothing may run before Allow", allowed.output.isEmpty())
            tap(button("Allow"), "Allow")
            assertTrue("session must close after the command: ${allowed.statuses}", waitFor(30_000) { "closed" in allowed.states("ci-allow") })
            assertEquals(listOf("awaiting_approval", "open", "closed"), allowed.states("ci-allow"))
            assertEquals(LiveProtocol.terminalBindingHash("ci-allow", dev, desktop, "user", "oneshot", command, "n-ci-allow"), (allowed.statuses.first { (it["state"] as JsonPrimitive).content == "open" }["binding"] as JsonPrimitive).content)
            assertEquals("dca-live-ok uid=$termuxUid", allowed.output.toString().trim())
            assertEquals(listOf(0), allowed.exits)
            assertEquals("0", (allowed.last("ci-allow")["exit_status"] as JsonPrimitive).content)

            // 4. The same request shape, denied: nothing runs and nothing comes back.
            val denied = FakeCoordinator()
            worker(denied, broker).onInbound("terminal_open", terminalOpen("ci-deny", "echo should-not-run"))
            assertTrue(device.wait(Until.hasObject(By.text("Allow a shell on this phone?")), 20_000))
            tap(button("Deny"), "Deny")
            assertTrue("session must end denied: ${denied.statuses}", waitFor(15_000) { "denied" in denied.states("ci-deny") })
            assertEquals(listOf("awaiting_approval", "denied"), denied.states("ci-deny"))
            assertFalse(denied.output.contains("should-not-run"))
            assertTrue(denied.exits.isEmpty() && denied.relayCalls.isEmpty())
        } finally {
            broker.disconnect()
        }
    }

    private companion object {
        const val VICTORSUITE = "com.termux"
        const val SETTINGS_ACTIVITY = "com.termux.victor.shellbroker.android.ShellBrokerSettingsActivity"
    }
}

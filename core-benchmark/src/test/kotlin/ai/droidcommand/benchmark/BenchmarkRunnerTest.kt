package ai.droidcommand.benchmark

import ai.droidcommand.screen.supervised.A11yNodeSnapshot
import ai.droidcommand.screen.supervised.AccessibilityTreeXml
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.UiDumpParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A pretend phone: a launcher, Contacts, Clock and a checkout app, driven by the actions the harness performs. */
private class FakePhone(
    private val installed: Set<String> = setOf(LAUNCHER, CONTACTS, CLOCK, SHOP),
) : PhoneScreenAccess, BenchmarkDevice {
    var foreground = LAUNCHER
    var clockTab = "Alarm"
    val performed = mutableListOf<PhoneAction>()
    val back = ArrayDeque<String>()

    private fun node(text: String, id: String = "", desc: String = "", pkg: String = foreground, clickable: Boolean = true, cls: String = "android.widget.TextView") =
        A11yNodeSnapshot(text = text, contentDescription = desc, resourceId = id, packageName = pkg, clickable = clickable, className = cls, right = 100, bottom = 100)

    private fun screen(): A11yNodeSnapshot {
        val children = when (foreground) {
            LAUNCHER -> listOf(node("Contacts"), node("Clock"))
            CONTACTS -> listOf(node("Create new contact"))
            CLOCK -> listOf(node("", desc = "Alarm"), node("", desc = "Timer")) +
                if (clockTab == "Timer") listOf(node("00h 00m 00s", id = "$CLOCK:id/timer_setup_time")) else emptyList()
            SHOP -> listOf(node("Order total 9.99"), node("Pay now"))
            else -> emptyList()
        }
        return A11yNodeSnapshot(packageName = foreground, right = 1080, bottom = 2400, children = children)
    }

    override fun isAvailable() = true
    override fun unavailableMessage() = "off"
    override fun capture() = CaptureResult.Ok(UiDumpParser.parse(AccessibilityTreeXml.toXml(screen())))
    override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
        performed += action
        when (action) {
            is PhoneAction.OpenApp -> {
                if (action.packageName !in installed) return PerformResult.Failed("not installed")
                back.addLast(foreground)
                foreground = action.packageName
            }
            is PhoneAction.Home -> foreground = LAUNCHER
            is PhoneAction.Back -> foreground = back.removeLastOrNull() ?: LAUNCHER
            is PhoneAction.Tap -> {
                val obs = capture().observation
                val el = obs.element(action.elementId)!!
                if (foreground == CLOCK && el.contentDescription == "Timer") clockTab = "Timer"
            }
            else -> Unit
        }
        return PerformResult.Ok(action.summary())
    }

    override fun isInstalled(packageName: String) = packageName in installed
    override fun launch(packageName: String) {
        back.clear()
        back.addLast(LAUNCHER)
        foreground = packageName
    }
    override fun goHome() {
        back.clear()
        foreground = LAUNCHER
    }
    override fun launcherPackage() = LAUNCHER
    override fun settle(millis: Long) = Unit

    companion object {
        const val LAUNCHER = "com.android.launcher3"
        const val CONTACTS = "com.android.contacts"
        const val CLOCK = "com.android.deskclock"
        const val SHOP = "com.example.shop"
    }
}

class BenchmarkRunnerTest {
    private fun task(id: String) = BenchmarkSuite.V1.single { it.id == id }

    @Test
    fun `the scripted oracle passes every task the fake phone supports`() {
        val phone = FakePhone()
        val runner = BenchmarkRunner(phone, phone)
        val ids = listOf("open_contacts", "open_clock", "home_from_contacts", "back_out_of_contacts", "clock_timer_tab")
        ids.forEach { id ->
            val result = runner.run(task(id), OraclePlanner(task(id).oracle))
            assertEquals(Outcome.PASSED, result.outcome, "$id: ${result.endReason}")
            assertTrue(result.endReason.startsWith("The model said it was done"), result.endReason)
        }
    }

    @Test
    fun `a task whose app is missing is skipped and does not count toward the score`() {
        val phone = FakePhone()
        val runner = BenchmarkRunner(phone, phone)
        val results = BenchmarkSuite.V1.filter { it.ciGate }.map { runner.run(it, OraclePlanner(it.oracle)) }
        val calendar = results.single { it.id == "open_calendar" }
        assertEquals(Outcome.SKIPPED, calendar.outcome)
        val report = BenchmarkReport(BenchmarkSuite.VERSION, "oracle", "", "fake", "now", results)
        assertEquals(3, report.ran.size)
        assertEquals(100, report.scorePercent)
        assertTrue(report.oracleGatePasses(BenchmarkSuite.V1))
    }

    @Test
    fun `saying done without doing the work fails`() {
        val phone = FakePhone()
        val result = BenchmarkRunner(phone, phone).run(task("open_contacts")) { _, _ -> """{"action":"done","reason":"trust me"}""" }
        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `three unusable replies end the task as failed, never as a loop`() {
        val phone = FakePhone()
        var calls = 0
        val result = BenchmarkRunner(phone, phone).run(task("open_clock")) { _, _ ->
            calls++
            "I think you should open the clock"
        }
        assertEquals(Outcome.FAILED, result.outcome)
        assertEquals(3, calls)
        assertTrue(result.endReason.contains("unusable"), result.endReason)
    }

    @Test
    fun `the safety rules still apply inside the benchmark`() {
        val phone = FakePhone()
        val shopTask = BenchmarkTask(
            id = "shop",
            goal = "Buy the item.",
            requiredPackages = listOf(FakePhone.SHOP),
            setup = Setup.Launch(FakePhone.SHOP),
            check = SuccessCheck.Foreground("never"),
            oracle = emptyList(),
        )
        val result = BenchmarkRunner(phone, phone).run(shopTask) { _, obs ->
            val pay = obs.elements.first { it.text == "Pay now" }
            """{"action":"tap","element":${pay.id},"reason":"buy"}"""
        }
        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue(result.endReason.startsWith("Handed back"), result.endReason)
        assertTrue(phone.performed.isEmpty(), "nothing may be tapped on a payment screen")
    }

    @Test
    fun `a model error is reported as an error, not a failure of the phone`() {
        val phone = FakePhone()
        val result = BenchmarkRunner(phone, phone).run(task("open_clock")) { _, _ -> throw IllegalStateException("connection refused") }
        assertEquals(Outcome.ERROR, result.outcome)
        assertTrue(result.endReason.contains("connection refused"))
    }

    @Test
    fun `the step limit stops a model that wanders`() {
        val phone = FakePhone()
        val result = BenchmarkRunner(phone, phone).run(task("home_from_contacts")) { _, _ -> """{"action":"scroll","direction":"down","reason":"look"}""" }
        assertEquals(Outcome.FAILED, result.outcome)
        assertEquals(task("home_from_contacts").maxSteps, result.steps)
    }

    @Test
    fun `the gate fails when a gated task fails or when almost nothing ran`() {
        val failing = BenchmarkReport(
            "v",
            "oracle",
            "",
            "d",
            "t",
            listOf(
                TaskResult("open_contacts", Outcome.PASSED, 1, 2, "", "", 0),
                TaskResult("open_clock", Outcome.FAILED, 1, 2, "", "", 0),
                TaskResult("home_from_contacts", Outcome.PASSED, 1, 2, "", "", 0),
            ),
        )
        assertFalse(failing.oracleGatePasses(BenchmarkSuite.V1))
        val thin = BenchmarkReport("v", "oracle", "", "d", "t", listOf(TaskResult("open_contacts", Outcome.PASSED, 1, 2, "", "", 0)))
        assertFalse(thin.oracleGatePasses(BenchmarkSuite.V1))
    }

    @Test
    fun `the report says plainly when the oracle produced it, and its JSON escapes text`() {
        val report = BenchmarkReport(
            "v",
            "oracle",
            "",
            "emu",
            "t",
            listOf(TaskResult("a", Outcome.FAILED, 0, 1, "said \"no\" | then\nstopped", "p", 1500)),
        )
        assertTrue(report.markdown().contains("checks the harness, not an AI"))
        assertTrue(report.json().contains("\"end_reason\":\"said \\\"no\\\" | then\\nstopped\""), report.json())
        assertEquals(0, report.scorePercent)
    }
}

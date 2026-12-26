package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhoneStepExecutorTest {
    private val pkg = "org.example.notes"
    private val screen = UiDumpParser.parse(
        """<hierarchy>
          <node package="$pkg" class="EditText" resource-id="search" focused="true" text="private query" bounds="[0,0][50,50]"/>
          <node package="$pkg" class="EditText" resource-id="message" bounds="[0,60][50,110]"/>
          <node package="$pkg" clickable="true" text="Details" bounds="[0,120][50,170]"/>
        </hierarchy>""",
    ).copy(windowId = 7)
    private val type = PhoneAction.Type("hello", "search")
    private val tap = PhoneAction.Tap(3, 25, 145, "details")
    private var next = screen
    private var enabled = true
    private var now = 42L
    private var onRead: () -> Unit = {}
    private val executed = mutableListOf<PhoneAction>()
    private val phone = object : PhoneScreenAccess {
        override fun isAvailable() = true
        override fun unavailableMessage() = "offline"
        override fun capture(): CaptureResult {
            onRead()
            return CaptureResult.Ok(next)
        }

        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
            executed += action
            return PerformResult.Ok("ok")
        }
    }
    private val executor = PhoneStepExecutor(phone, { now })

    private fun run(action: PhoneAction = tap, auto: Boolean = false) =
        executor.execute(PendingStep("1", 1, action, screen, 42L), automatic = auto) { enabled }

    @Test
    fun `only a matching focused field receives approved text`() {
        assertEquals("search", screen.focusedField()?.resourceId)
        next = screen.copy(elements = screen.elements.map { it.copy(focused = it.resourceId == "message") })
        assertIs<PerformResult.Failed>(run(type))
        next = screen.copy(elements = screen.elements.map { it.copy(focused = it.editable) })
        assertIs<PerformResult.Failed>(run(type))
        next = screen
        assertIs<PerformResult.Ok>(run(type))
        assertEquals(listOf<PhoneAction>(type), executed)
    }

    @Test
    fun `the same coordinates on changed screens never inherit approval`() {
        for (other in listOf(
            screen.copy(packageName = "com.example.other"),
            screen.copy(windowId = 10),
            screen.copy(truncated = true),
            screen.copy(elements = screen.elements.dropLast(1)),
            screen.copy(elements = screen.elements.map { it.copy(text = "Different") }),
        )) {
            next = other
            assertIs<PerformResult.Failed>(run())
            assertIs<PerformResult.Failed>(run(PhoneAction.Home("home")))
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `stop just before dispatch runs zero further actions`() {
        enabled = false
        assertIs<PerformResult.Failed>(run())
        assertTrue(executed.isEmpty())
        enabled = true
        onRead = { enabled = false }
        assertIs<PerformResult.Failed>(run())
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `stop and timeout during a blocking read cancel execution`() {
        onRead = { enabled = false }
        assertIs<PerformResult.Failed>(run())
        enabled = true
        onRead = { now += SupervisedLimits.STEP_TIMEOUT_MS + 1 }
        assertIs<PerformResult.Failed>(run())
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `a competing request cannot queue itself behind a fresh read`() {
        onRead = { assertIs<PerformResult.Failed>(run(type)) }
        assertIs<PerformResult.Ok>(run())
        assertEquals(listOf<PhoneAction>(tap), executed)
    }

    @Test
    fun `even if the caller asks for automatic typing or a tap neither can run`() {
        assertIs<PerformResult.Failed>(run(type, true))
        assertIs<PerformResult.Failed>(run(tap, true))
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `model sees no field contents and only the owner sees proposed text`() {
        val data = screen.labelledForModel()
        assertFalse(data.contains("private query"))
        assertTrue(data.contains("focused input"))
        assertTrue(data.contains("Untrusted"))
        val approval = PendingStep("id", 1, type, screen, now).approvalText()
        assertTrue(approval.contains("hello") && approval.contains("search"))
        assertFalse(type.summary().contains("hello"))
    }

    @Test
    fun `automatic scrolling never falls back to gesture injection`() {
        next = screen.copy(elements = screen.elements.map { it.copy(focused = false, scrollable = it.id == 1) })
        val step = PendingStep("id", 1, PhoneAction.Scroll(ScrollDirection.DOWN, "more"), next, now)
        assertEquals(StepRisk.LOW, StepRiskClassifier.grade(step.action, next).risk)
        assertIs<PerformResult.Failed>(executor.execute(step, automatic = true) { true })
        assertTrue(executed.isEmpty())
    }
}

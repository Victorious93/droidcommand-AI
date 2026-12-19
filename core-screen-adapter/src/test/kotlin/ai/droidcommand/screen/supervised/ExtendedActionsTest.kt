package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExtendedActionsTest {
    private fun screen(text: String) = UiDumpParser.parse(
        """<hierarchy><node class="Button" text="$text" clickable="true" package="org.example.notes" bounds="[10,10][90,90]"/></hierarchy>""",
    )

    private val original = screen("Details")
    private var current = original
    private var now = 0L
    private var active = true
    private var onTick: () -> Unit = {}
    private val phone = object : PhoneScreenAccess {
        override fun isAvailable() = true
        override fun unavailableMessage() = "off"
        override fun capture() = CaptureResult.Ok(current)
        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult = error("Waiting must never inject input")
    }
    private val executor = PhoneStepExecutor(phone, { now }) {
        now += it
        onTick()
    }

    private fun parse(raw: String) = assertIs<PlanResult.Ok>(StepPlanner.parse(raw, original)).action

    private fun waitStep(): PerformResult {
        val step = PendingStep("id", 1, PhoneAction.WaitForElement("Ready", "loaded"), original, now)
        return executor.execute(step) { active }
    }

    @Test
    fun `long press is distinct from a tap and uses a real element`() {
        val action = assertIs<PhoneAction.Tap>(parse("""{"action":"long_press","element":1}"""))
        assertTrue(action.longPress)
        assertEquals(50, action.x)
        assertTrue(PendingStep("id", 1, action, original, now).approvalText().contains("Long-press"))
        assertFalse(assertIs<PhoneAction.Tap>(parse("""{"action":"tap","element":1}""")).longPress)
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"long_press","x":50,"y":50}""", original))
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"tap","action":"long_press","element":1}""", original))
    }

    @Test
    fun `finger paths use display dimensions and reject invalid distances`() {
        val swipe = assertIs<PhoneAction.Swipe>(parse("""{"action":"swipe","direction":"left","percent":40}"""))
        assertContentEquals(intArrayOf(700, 300, 300, 300), swipe.path(1000, 600))
        assertContentEquals(intArrayOf(300, 300, 300, 700), swipe.copy(direction = ScrollDirection.DOWN).path(600, 1000))
        for (value in listOf("9", "71", "0", "1.5", "4294967306")) {
            assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"swipe","direction":"left","percent":$value}""", original))
        }
    }

    @Test
    fun `wait observes a label exactly and never performs an action`() {
        current = screen("Not Ready")
        onTick = { if (now >= 500) current = screen("Ready") }
        assertIs<PerformResult.Ok>(waitStep())
        assertEquals(500L, now)
    }

    @Test
    fun `wait rejects changed app payment screen and cancellation`() {
        onTick = { current = screen("Ready").copy(packageName = "different.app") }
        assertIs<PerformResult.Failed>(waitStep())
        current = original
        onTick = { current = screen("Pay now") }
        assertIs<PerformResult.Failed>(waitStep())
        current = original
        onTick = { active = false }
        assertIs<PerformResult.Failed>(waitStep())
        assertEquals(750L, now)
    }

    @Test
    fun `wait expires and refuses sensitive selectors`() {
        assertIs<PerformResult.Failed>(waitStep())
        assertEquals(5000L, now)
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"wait_for_element","text":"123456"}""", original))
    }

    @Test
    fun `recordings preserve all three operations and require owner approval`() {
        val actions = listOf(
            parse("""{"action":"long_press","element":1}"""),
            parse("""{"action":"swipe","direction":"down","percent":20}"""),
            parse("""{"action":"wait_for_element","text":"Ready"}"""),
        )
        val steps = actions.mapIndexed { i, action ->
            assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(action, original).risk)
            RecordingCapture.fromApproved(PendingStep("step", i + 1, action, original, now), "", "")!!
        }
        val rec = PhoneRecording("rec", "Test", "Verify", 42L, "run", true, false, steps)
        val encoded = RecordingCodec.encode(rec)
        val decoded = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(encoded)).recording
        val replay = ReplayRun(enabled = { true })
        assertIs<ReplayDecision.ShowSteps>(replay.start(decoded))
        replay.confirmPreview()
        for (action in actions) {
            val pending = assertIs<AfterObservation.AwaitingApproval>(replay.ingestObservation(original)).pending
            assertEquals(action, pending.action)
            assertIs<ApproveDecision.Run>(replay.approve(pending.id))
            replay.executed(true, "ok")
        }
        assertIs<RecordingCodec.ParseResult.Rejected>(RecordingCodec.parse(encoded.replace("\"percent\": 20", "\"percent\": 120")))
    }
}

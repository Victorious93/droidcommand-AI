package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TrustedAutonomyTest {
    private var autonomy = true
    private val now = 1_000L

    private fun run(maxAuto: Int = StepRiskClassifier.MAX_AUTO_STEPS_IN_A_ROW) = SupervisedRun(
        enabled = { true },
        stepTimeoutMs = 1_000L,
        nowMs = { now },
        trustedAutonomy = { autonomy },
        maxAutoStepsInARow = maxAuto,
    )

    private fun screen(vararg nodes: String) = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.app" class="android.widget.FrameLayout" scrollable="true" resource-id="com.example.app:id/list" bounds="[0,0][100,100]">
            ${nodes.joinToString("\n")}
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    private fun button(text: String, clickable: Boolean = true) =
        """<node text="$text" clickable="$clickable" class="android.widget.Button" package="com.example.app" bounds="[10,10][90,40]"/>"""

    private val searchBox =
        """<node text="" resource-id="com.example.app:id/search_src_text" class="android.widget.EditText" package="com.example.app" bounds="[10,50][90,70]"/>"""
    private val messageBox =
        """<node text="Message" resource-id="com.example.app:id/compose" class="android.widget.EditText" package="com.example.app" bounds="[10,50][90,70]"/>"""

    private fun plan(s: SupervisedRun, json: String, obs: ScreenObservation): AfterPlan {
        assertIs<AfterObservation.AskModel>(s.ingestObservation(obs))
        return s.ingestModel(json, obs)
    }

    // --- classifier ---

    @Test
    fun `only vertical scrolling on a scrollable screen is low risk`() {
        val obs = screen(button("Videos"))
        val down = PhoneAction.Scroll(ScrollDirection.DOWN, "more")
        assertEquals(StepRisk.LOW, StepRiskClassifier.grade(down, obs).risk)
        val fixed = obs.copy(elements = obs.elements.map { it.copy(scrollable = false) })
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(down, fixed).risk)
        for (a in listOf(
            PhoneAction.Scroll(ScrollDirection.LEFT, "more"),
            PhoneAction.Back("leave"),
            PhoneAction.Home("home"),
            PhoneAction.OpenApp("com.google.android.youtube", "open"),
        )) {
            assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(a, obs).risk, a.toString())
        }
    }

    @Test
    fun `all taps need approval regardless of language or label`() {
        val obs = screen(button("Videos"), button("Post reply"), button("Save changes"), button(""), button("Call Mom"), button("Confirmar"))
        for (id in 1..7) {
            assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Tap(id, 0, 0, "x"), obs).risk, "element $id")
        }
    }

    @Test
    fun `non clickable or unknown element needs approval`() {
        val obs = screen(button("Videos", clickable = false))
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Tap(1, 0, 0, "x"), obs).risk)
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Tap(99, 0, 0, "x"), obs).risk)
    }

    @Test
    fun `typing always needs approval even on a search screen`() {
        val search = screen(searchBox)
        val compose = screen(messageBox)
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Type("lofi music", "q"), search).risk)
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Type("a\nb", "q"), search).risk)
        assertEquals(StepRisk.NEEDS_APPROVAL, StepRiskClassifier.grade(PhoneAction.Type("hi mom", "q"), compose).risk)
    }

    // --- run loop ---

    @Test
    fun `with the switch off every step waits for approval`() {
        autonomy = false
        val s = run()
        s.start("scroll")
        val planned = plan(s, """{"action":"scroll","direction":"down","reason":"more"}""", screen(button("Videos")))
        assertIs<AfterPlan.AwaitingApproval>(planned)
        assertIs<SupervisedState.AwaitingApproval>(s.state)
    }

    @Test
    fun `low risk step auto runs and moves straight to executing`() {
        val s = run()
        s.start("scroll")
        val planned = plan(s, """{"action":"scroll","direction":"down","reason":"more"}""", screen(button("Videos")))
        assertIs<AfterPlan.AutoRun>(planned)
        assertIs<SupervisedState.Executing>(s.state)
        assertEquals(SupervisedDecision.ReadScreen, s.executed(true, "scrolled"))
        assertEquals(1, s.stepsTaken)
        assertEquals(1, s.autoStepsInARow)
    }

    @Test
    fun `risky tap still waits and carries the grade`() {
        val s = run()
        s.start("reply")
        val planned = plan(s, """{"action":"tap","element":2,"reason":"reply"}""", screen(button("Post reply")))
        val waiting = assertIs<AfterPlan.AwaitingApproval>(planned)
        assertEquals(StepRisk.NEEDS_APPROVAL, waiting.grade?.risk)
        assertTrue(waiting.grade!!.reason.isNotBlank())
    }

    @Test
    fun `hand back screens are never auto run`() {
        val s = run()
        s.start("pay")
        val obs = screen(button("Videos"), button("Pay now"))
        assertIs<AfterObservation.HandBack>(s.ingestObservation(obs))
    }

    @Test
    fun `auto runs stop at the cap until the owner taps once`() {
        val s = run(maxAuto = 2)
        s.start("scroll a lot")
        val obs = screen(button("Videos"))
        val scroll = """{"action":"scroll","direction":"down","reason":"more"}"""
        repeat(2) {
            assertIs<AfterPlan.AutoRun>(plan(s, scroll, screen(button("Page $it"))))
            s.executed(true, "scrolled")
        }
        val third = assertIs<AfterPlan.AwaitingApproval>(plan(s, scroll, obs))
        assertIs<ApproveDecision.Run>(s.approve(third.pending.id))
        assertEquals(0, s.autoStepsInARow)
        s.executed(true, "scrolled")
        assertIs<AfterPlan.AutoRun>(plan(s, scroll, obs))
    }

    @Test
    fun `auto scrolling stops on an unchanged screen or a short cycle`() {
        val scroll = """{"action":"scroll","direction":"down"}"""
        for (pages in listOf(listOf("A"), listOf("A", "B"))) {
            val s = run()
            s.start("Find the next event")
            for (page in pages) {
                assertIs<AfterPlan.AutoRun>(plan(s, scroll, screen(button(page))))
                s.executed(true, "scrolled")
            }
            assertIs<AfterPlan.Stopped>(plan(s, scroll, screen(button("A"))))
            assertIs<SupervisedState.Stopped>(s.state)
        }
    }

    @Test
    fun `stop during an auto run ends it`() {
        val s = run()
        s.start("scroll")
        assertIs<AfterPlan.AutoRun>(plan(s, """{"action":"scroll","direction":"down","reason":"more"}""", screen(button("Videos"))))
        s.stop("Owner stopped")
        assertIs<SupervisedDecision.Denied>(s.executed(true, "scrolled"))
        assertIs<SupervisedState.Stopped>(s.state)
    }
}

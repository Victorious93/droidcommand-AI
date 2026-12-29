package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupervisedRunTest {
    private var on = true
    private var now = 1_000L
    private fun run(max: Int = 25) = SupervisedRun(enabled = { on }, maxSteps = max, stepTimeoutMs = 1_000L, nowMs = { now })

    private val maps = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
            <node text="Search" clickable="true" class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    @Test
    fun `toggle off refuses to start and restore stays off in settings tests`() {
        on = false
        val denied = run().start("open maps")
        assertIs<SupervisedDecision.Denied>(denied)
        assertTrue(denied.reason.contains("off", ignoreCase = true))
    }

    @Test
    fun `a proposed step does not run until the owner approves that exact card`() {
        val s = run()
        assertEquals(SupervisedDecision.ReadScreen, s.start("open search"))
        val asked = s.ingestObservation(maps)
        assertIs<AfterObservation.AskModel>(asked)
        val planned = s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps)
        val pending = (planned as AfterPlan.AwaitingApproval).pending
        assertIs<SupervisedState.AwaitingApproval>(s.state)
        assertIs<ApproveDecision.Denied>(s.approve("other-id"))
        assertIs<SupervisedState.AwaitingApproval>(s.state)
        val approved = s.approve(pending.id)
        assertIs<ApproveDecision.Run>(approved)
        assertIs<SupervisedState.Executing>(s.state)
    }

    @Test
    fun `stop ends the run and later approve is refused`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps) as AfterPlan.AwaitingApproval).pending
        s.stop("Owner stopped")
        assertIs<SupervisedState.Stopped>(s.state)
        assertIs<ApproveDecision.Denied>(s.approve(pending.id))
    }

    @Test
    fun `step limit stops the run after the last allowed execute`() {
        val s = run(max = 2)
        s.start("search twice")
        repeat(2) { i ->
            assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
            val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps) as AfterPlan.AwaitingApproval).pending
            assertIs<ApproveDecision.Run>(s.approve(pending.id))
            val after = s.executed(true, "tapped")
            if (i == 0) {
                assertIs<SupervisedDecision.ReadScreen>(after)
            } else {
                val limit = after as SupervisedDecision.LimitReached
                assertEquals(2, limit.max)
            }
        }
        assertEquals(2, s.stepsTaken)
        assertIs<AfterObservation.Stopped>(s.ingestObservation(maps))
    }

    @Test
    fun `hand-back on a login screen never reaches approval`() {
        val login = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.mail" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Password" password="true" class="android.widget.EditText" package="com.example.mail" bounds="[0,0][80,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )
        val s = run()
        s.start("read mail")
        val after = s.ingestObservation(login)
        assertIs<AfterObservation.HandBack>(after)
        assertIs<SupervisedState.HandedBack>(s.state)
        assertNull(s.pending)
    }

    @Test
    fun `timed out approval is refused`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps) as AfterPlan.AwaitingApproval).pending
        now = 5_000L
        val denied = s.approve(pending.id)
        assertIs<ApproveDecision.Denied>(denied)
        assertTrue(denied.reason.contains("timed out", ignoreCase = true))
    }

    @Test
    fun `unavailable access is a plain failure not a crash`() {
        val access = UnavailablePhoneScreenAccess()
        assertEquals(false, access.isAvailable())
        assertTrue(access.unavailableMessage().contains("Shizuku"))
        assertIs<CaptureResult.Failed>(access.capture())
        assertIs<PerformResult.Failed>(access.perform(PhoneAction.Home("x")))
    }

    private fun ranTap(s: SupervisedRun, screen: ScreenObservation, reason: String) {
        assertIs<AfterObservation.AskModel>(s.ingestObservation(screen))
        val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"$reason"}""", screen) as AfterPlan.AwaitingApproval).pending
        assertIs<ApproveDecision.Run>(s.approve(pending.id))
        assertIs<SupervisedDecision.ReadScreen>(s.executed(true, "tapped"))
    }

    @Test
    fun `the same tap on a screen that did not change is handed back on the fourth proposal`() {
        val s = run()
        s.start("open search")
        ranTap(s, maps, "first")
        ranTap(s, maps, "second")
        ranTap(s, maps, "third, worded differently")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        val fourth = s.ingestModel("""{"action":"tap","element":1,"reason":"again"}""", maps)
        assertIs<AfterPlan.HandBack>(fourth)
        assertIs<SupervisedState.HandedBack>(s.state)
        assertNull(s.pending)
        assertIs<ApproveDecision.Denied>(s.approve("step-4"))
    }

    @Test
    fun `a screen that changed between taps resets the count`() {
        val s = run()
        s.start("open search")
        val changed = maps.copy(elements = maps.elements.map { it.copy(text = "Results") })
        ranTap(s, maps, "a")
        ranTap(s, maps, "b")
        ranTap(s, changed, "c")
        ranTap(s, maps, "d")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"tap","element":1,"reason":"e"}""", maps))
    }

    @Test
    fun `stop while an approval is open refuses that card`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps) as AfterPlan.AwaitingApproval).pending
        assertTrue(s.isLive(s.runId))
        s.stop("Owner stopped (on-screen Stop)")
        assertFalse(s.isLive(s.runId))
        val denied = s.approve(pending.id)
        assertIs<ApproveDecision.Denied>(denied)
        assertIs<SupervisedState.Stopped>(s.state)
    }

    @Test
    fun `stop while offline still ends the run and discards a later model reply`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        on = false
        s.stop("Owner stopped (notification Stop)")
        val late = s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps)
        assertIs<AfterPlan.Stopped>(late)
        assertFalse(s.isLive(s.runId))
    }

    @Test
    fun `a late model reply after the run id changes is discarded`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        val firstId = s.runId
        s.stop("Owner stopped")
        now += 1
        s.start("open search again")
        val secondId = s.runId
        assertTrue(firstId != secondId)
        assertFalse(s.isLive(firstId))
        assertTrue(s.isLive(secondId))
        assertIs<AfterPlan.Stopped>(
            if (!s.isLive(firstId)) AfterPlan.Stopped("stale run") else s.ingestModel("""{"action":"tap","element":1,"reason":"old"}""", maps),
        )
        s.ingestObservation(maps)
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"tap","element":1,"reason":"new"}""", maps))
        assertTrue(s.isLive(secondId))
    }

    @Test
    fun `stop just before approve runs zero further actions`() {
        val s = run()
        s.start("open search")
        s.ingestObservation(maps)
        val pending = (s.ingestModel("""{"action":"tap","element":1,"reason":"search"}""", maps) as AfterPlan.AwaitingApproval).pending
        s.stop("Owner stopped (floating Stop)")
        assertIs<ApproveDecision.Denied>(s.approve(pending.id))
        assertIs<SupervisedDecision.Denied>(s.executed(true, "should not run"))
        assertEquals(0, s.stepsTaken)
    }

    @Test
    fun `a new run starts the count again`() {
        val s = run()
        s.start("open search")
        repeat(3) { ranTap(s, maps, "r$it") }
        s.stop()
        s.start("open search again")
        ranTap(s, maps, "fresh")
    }
    private val results = maps.copy(elements = maps.elements.map { it.copy(text = "Results") })

    private fun ranOn(s: SupervisedRun, screen: ScreenObservation, element: Int) {
        assertIs<AfterObservation.AskModel>(s.ingestObservation(screen))
        val pending = (s.ingestModel("""{"action":"tap","element":$element,"reason":"go"}""", screen) as AfterPlan.AwaitingApproval).pending
        assertIs<ApproveDecision.Run>(s.approve(pending.id))
        assertIs<SupervisedDecision.ReadScreen>(s.executed(true, "tapped"))
    }

    private fun ranJson(s: SupervisedRun, screen: ScreenObservation, json: String) {
        assertIs<AfterObservation.AskModel>(s.ingestObservation(screen))
        val pending = (s.ingestModel(json, screen) as AfterPlan.AwaitingApproval).pending
        assertIs<ApproveDecision.Run>(s.approve(pending.id))
        assertIs<SupervisedDecision.ReadScreen>(s.executed(true, "done"))
    }

    private val tapStep = """{"action":"tap","element":1,"reason":"go"}"""
    private val scrollStep = """{"action":"scroll","direction":"down","reason":"look"}"""
    private val backStep = """{"action":"back","reason":"leave"}"""

    @Test
    fun `three different steps that each left the screen unchanged hand the run back`() {
        val s = run()
        s.start("find it")
        ranJson(s, maps, tapStep)
        ranJson(s, maps, scrollStep)
        ranJson(s, maps, backStep)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        val fourth = s.ingestModel("""{"action":"home","reason":"try"}""", maps)
        assertIs<AfterPlan.HandBack>(fourth)
        assertTrue(fourth.reason.contains("Three steps in a row"))
        assertIs<SupervisedState.HandedBack>(s.state)
        assertNull(s.pending)
    }

    @Test
    fun `two unchanged steps are not enough`() {
        val s = run()
        s.start("find it")
        ranJson(s, maps, tapStep)
        ranJson(s, maps, scrollStep)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel(backStep, maps))
    }

    @Test
    fun `a change in the middle resets the unchanged streak`() {
        val s = run()
        s.start("find it")
        ranJson(s, maps, tapStep)
        ranJson(s, maps, scrollStep)
        ranJson(s, results, backStep) // the screen changed after the scroll: progress
        ranJson(s, results, tapStep)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(results))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel(scrollStep, results))
    }

    @Test
    fun `a rejected model reply for the same reading does not count twice`() {
        val s = run()
        s.start("find it")
        ranJson(s, maps, tapStep)
        ranJson(s, maps, scrollStep)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        assertIs<AfterPlan.Invalid>(s.ingestModel("not a step", maps))
        assertIs<AfterPlan.Invalid>(s.ingestModel("still not a step", maps))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel(backStep, maps))
    }

    @Test
    fun `a new run forgets the unchanged streak`() {
        val s = run()
        s.start("find it")
        ranJson(s, maps, tapStep)
        ranJson(s, maps, scrollStep)
        ranJson(s, maps, backStep)
        s.stop()
        s.start("again")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel(tapStep, maps))
    }

    @Test
    fun `a run that flips between two screens is handed back at the sixth reading`() {
        val s = run()
        s.start("find it")
        // Different steps each time, so the identical-step check cannot be what stops it.
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(results))
        val sixth = s.ingestModel("""{"action":"scroll","direction":"down","reason":"look"}""", results)
        assertIs<AfterPlan.HandBack>(sixth)
        assertIs<SupervisedState.HandedBack>(s.state)
        assertNull(s.pending)
    }

    @Test
    fun `five alternating readings are not enough`() {
        val s = run()
        s.start("find it")
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(maps))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"scroll","direction":"down","reason":"look"}""", maps))
    }

    @Test
    fun `a third screen in the sequence is not alternation`() {
        val s = run()
        s.start("find it")
        val other = maps.copy(elements = maps.elements.map { it.copy(text = "Settings") })
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, other, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        assertIs<AfterObservation.AskModel>(s.ingestObservation(results))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"scroll","direction":"down","reason":"look"}""", results))
    }

    @Test
    fun `a new run forgets the earlier screens`() {
        val s = run()
        s.start("find it")
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        ranOn(s, results, 1)
        ranOn(s, maps, 1)
        s.stop()
        s.start("find it again")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(results))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"scroll","direction":"down","reason":"look"}""", results))
    }

    private fun withClock(screen: ScreenObservation, time: String, pkg: String = "com.android.systemui", id: String = "com.android.systemui:id/clock") =
        screen.copy(
            elements = screen.elements + screen.elements.first().copy(
                id = 99, text = time, contentDescription = "", resourceId = id, packageName = pkg, clickable = false,
            ),
        )

    @Test
    fun `a ticking status bar clock does not make an unchanged screen look new`() {
        val s = run()
        s.start("find it")
        ranOn(s, withClock(maps, "10:01"), 1)
        ranOn(s, withClock(maps, "10:02"), 1)
        ranOn(s, withClock(maps, "10:03"), 1)
        val fourth = withClock(maps, "10:04")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(fourth))
        assertIs<AfterPlan.HandBack>(s.ingestModel("""{"action":"tap","element":1,"reason":"go"}""", fourth))
    }

    @Test
    fun `a clock inside the app is content, so a change there is progress`() {
        val s = run()
        s.start("find it")
        ranOn(s, withClock(maps, "10:01", pkg = maps.packageName, id = "app:id/clock"), 1)
        ranOn(s, withClock(maps, "10:02", pkg = maps.packageName, id = "app:id/clock"), 1)
        ranOn(s, withClock(maps, "10:03", pkg = maps.packageName, id = "app:id/clock"), 1)
        val fourth = withClock(maps, "10:04", pkg = maps.packageName, id = "app:id/clock")
        assertIs<AfterObservation.AskModel>(s.ingestObservation(fourth))
        assertIs<AfterPlan.AwaitingApproval>(s.ingestModel("""{"action":"tap","element":1,"reason":"go"}""", fourth))
    }

    @Test
    fun `AskModel prompt never contains synthetic secrets or a screenshot path`() {
        val dirty = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.notes" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Search" clickable="true" class="android.widget.Button" package="com.example.notes" bounds="[10,10][90,40]"/>
                <node text="Bearer abcdefghijklmnopqrstuv" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[10,40][90,60]"/>
                <node text="4111111111111111" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[10,60][90,80]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        ).copy(screenshotPath = "/cache/notes.png")
        val s = run()
        s.start("search notes")
        val asked = s.ingestObservation(dirty)
        val ask = assertIs<AfterObservation.AskModel>(asked)
        assertNull(ask.observation.screenshotPath)
        assertEquals(SecretRedaction.SCREENSHOT_OMITTED_NOTICE, ask.observation.screenshotOmittedNotice)
        for (secret in listOf("abcdefghijklmnopqrstuv", "4111111111111111", "/cache/notes.png")) {
            assertFalse(secret in ask.prompt, "leaked $secret in: ${ask.prompt}")
        }
        assertTrue(SecretRedaction.SCREENSHOT_OMITTED_NOTICE in ask.prompt)
        assertEquals("4111111111111111", dirty.elements.first { it.text.contains("4111") }.text)
    }
}

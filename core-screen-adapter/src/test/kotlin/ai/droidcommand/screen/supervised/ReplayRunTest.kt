package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplayRunTest {
    private var on = true
    private var now = 1_000L
    private fun run() = ReplayRun(enabled = { on }, stepTimeoutMs = 1_000L, nowMs = { now })

    private val maps = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
            <node text="Search" resource-id="com.example.maps:id/search" clickable="true"
                  class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    private val recording = PhoneRecording(
        id = "rec-1",
        name = "Open search",
        goal = "open search",
        createdAtMs = 1L,
        sourceRunId = "run-1",
        enabled = true,
        imported = false,
        steps = listOf(
            RecordedStep(
                index = 1,
                kind = RecordedKind.TAP,
                reason = "search",
                target = RecordedTarget(
                    label = "Search",
                    text = "Search",
                    contentDescription = "",
                    resourceId = "com.example.maps:id/search",
                    className = "android.widget.Button",
                    packageName = "com.example.maps",
                    bounds = "[10,10][90,40]",
                ),
            ),
            RecordedStep(index = 2, kind = RecordedKind.HOME, reason = "home"),
        ),
    )

    @Test
    fun `replay shows every step first and still needs an owner tap per step`() {
        val s = run()
        val started = s.start(recording)
        val preview = started as ReplayDecision.ShowSteps
        assertEquals(2, preview.steps.size)
        assertIs<ReplayState.Previewing>(s.state)
        assertIs<AfterObservation.Denied>(s.ingestObservation(maps))
        assertIs<ApproveDecision.Denied>(s.approve("replay-step-1"))
        assertEquals(ReplayDecision.ReadScreen, s.confirmPreview())
        val after = s.ingestObservation(maps)
        val waiting = after as AfterObservation.AwaitingApproval
        assertIs<ReplayState.AwaitingApproval>(s.state)
        assertIs<ApproveDecision.Denied>(s.approve("other-id"))
        assertIs<ReplayState.AwaitingApproval>(s.state)
        val approved = s.approve(waiting.pending.id)
        assertIs<ApproveDecision.Run>(approved)
        val tap = approved.pending.action as PhoneAction.Tap
        assertEquals(50, tap.x)
        assertEquals(25, tap.y)
        assertEquals(ReplayDecision.ReadScreen, s.executed(true, "tapped"))
        val home = s.ingestObservation(maps) as AfterObservation.AwaitingApproval
        assertIs<PhoneAction.Home>(home.pending.action)
        assertIs<ApproveDecision.Run>(s.approve(home.pending.id))
        val done = s.executed(true, "home")
        assertIs<ReplayDecision.Finished>(done)
    }

    @Test
    fun `a mismatched screen stops and does not tap`() {
        val other = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Menu" clickable="true" class="android.widget.Button"
                      package="com.example.maps" bounds="[10,10][90,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )
        val s = run()
        s.start(recording)
        s.confirmPreview()
        val after = s.ingestObservation(other)
        assertIs<AfterObservation.HandBack>(after)
        assertIs<ReplayState.Mismatch>(s.state)
        assertNull(s.pending)
        assertIs<ApproveDecision.Denied>(s.approve("replay-step-1"))
    }

    @Test
    fun `stop ends the replay and later approve is refused`() {
        val s = run()
        s.start(recording)
        s.confirmPreview()
        val waiting = s.ingestObservation(maps) as AfterObservation.AwaitingApproval
        s.stop("Owner stopped")
        assertIs<ReplayState.Stopped>(s.state)
        assertIs<ApproveDecision.Denied>(s.approve(waiting.pending.id))
    }

    @Test
    fun `toggle off refuses to start`() {
        on = false
        val denied = run().start(recording)
        assertIs<ReplayDecision.Denied>(denied)
        assertTrue(denied.reason.contains("off", ignoreCase = true))
    }

    @Test
    fun `disabled recording refuses to start`() {
        val denied = run().start(recording.copy(enabled = false, imported = true))
        assertIs<ReplayDecision.Denied>(denied)
        assertTrue(denied.reason.contains("off", ignoreCase = true))
    }

    @Test
    fun `login screen during replay hands back`() {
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
        s.start(recording)
        s.confirmPreview()
        val after = s.ingestObservation(login)
        assertIs<AfterObservation.HandBack>(after)
        assertNull(s.pending)
    }
}

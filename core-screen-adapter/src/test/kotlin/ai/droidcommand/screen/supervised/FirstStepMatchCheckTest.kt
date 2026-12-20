package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirstStepMatchCheckTest {
    private var supervised = true
    private var recordAndReplay = true
    private var now = 1_000L
    private var modelRequests = 0
    private val access = FakeAccess(next = CaptureResult.Ok(maps))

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

    private fun checker(): FirstStepMatchCheck {
        access.performed.clear()
        access.captures = 0
        modelRequests = 0
        return FirstStepMatchCheck(
            supervisedEnabled = { supervised },
            recordAndReplayEnabled = { recordAndReplay },
            accessAvailable = { access.isAvailable() },
            capture = { access.capture() },
            log = { },
        )
    }

    @Test
    fun `matching first step is Matches and does not tap or ask a model`() {
        access.next = CaptureResult.Ok(maps)
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckState.MATCHES, result.state)
        assertEquals("Matches", result.message())
        assertNoSideEffects(check)
        assertEquals(1, access.captures)
    }

    @Test
    fun `a mismatching screen is Does not match with a redacted reason`() {
        access.next = CaptureResult.Ok(menu)
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckState.DOES_NOT_MATCH, result.state)
        assertEquals(FirstStepCheckCode.TARGET_MISSING, result.code)
        assertTrue(result.message().startsWith("Doesn't match"))
        assertNoLeak(result, check, "Menu")
        assertNoSideEffects(check)
    }

    @Test
    fun `a changed app screen is Does not match and is not a hit`() {
        access.next = CaptureResult.Ok(otherApp)
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckState.DOES_NOT_MATCH, result.state)
        assertEquals(FirstStepCheckCode.CHANGED, result.code)
        assertTrue(result.reason.contains("different screen"))
        assertNoLeak(result, check, "com.example.mail", "Inbox")
        assertNoSideEffects(check)
    }

    @Test
    fun `a sensitive password screen is Does not match and never leaks secrets`() {
        val secret = "s3cret-password-XYZ"
        val card = "4111111111111111"
        access.next = CaptureResult.Ok(passwordScreen(secret, card))
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckState.DOES_NOT_MATCH, result.state)
        assertEquals(FirstStepCheckCode.SENSITIVE, result.code)
        assertTrue(result.reason.contains("needs you"))
        assertNoLeak(result, check, secret, card, "hunter2", "Password")
        assertNoSideEffects(check)
        // Replay would also stop; the check must not have started one.
        assertEquals(1, access.captures)
        assertTrue(access.performed.isEmpty())
    }

    @Test
    fun `leaving the foreground expires the preview`() {
        access.next = CaptureResult.Ok(maps)
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckState.MATCHES, result.state)
        assertEquals(FirstStepCheckState.MATCHES, check.lastResult?.state)
        check.leaveForeground()
        assertNull(check.lastResult)
        val blocked = check.check(recording)
        assertEquals(FirstStepCheckState.CANNOT_CHECK, blocked.state)
        assertEquals(FirstStepCheckCode.NOT_FOREGROUND, blocked.code)
        assertNull(check.lastResult)
        assertEquals(1, access.captures)
        check.enterForeground()
        val again = check.check(recording)
        assertEquals(FirstStepCheckState.MATCHES, again.state)
        assertNoSideEffects(check)
    }

    @Test
    fun `a match is advisory replay still shows steps and still needs an approve tap`() {
        access.next = CaptureResult.Ok(maps)
        val check = checker()
        assertEquals(FirstStepCheckState.MATCHES, check.check(recording).state)
        val replay = ReplayRun(enabled = { true }, stepTimeoutMs = 1_000L, nowMs = { now })
        val started = replay.start(recording)
        assertIs<ReplayDecision.ShowSteps>(started)
        assertIs<ReplayState.Previewing>(replay.state)
        assertIs<AfterObservation.Denied>(replay.ingestObservation(maps))
        assertIs<ApproveDecision.Denied>(replay.approve("replay-step-1"))
        assertEquals(ReplayDecision.ReadScreen, replay.confirmPreview())
        val waiting = replay.ingestObservation(maps)
        assertIs<AfterObservation.AwaitingApproval>(waiting)
        assertTrue(access.performed.isEmpty())
        assertEquals(0, modelRequests)
        assertEquals(1, access.captures)
    }

    @Test
    fun `can't check when screen access is off`() {
        access.available = false
        try {
            val result = checker().check(recording)
            assertEquals(FirstStepCheckState.CANNOT_CHECK, result.state)
            assertEquals(FirstStepCheckCode.NO_ACCESS, result.code)
            assertEquals(0, access.captures)
            assertTrue(access.performed.isEmpty())
        } finally {
            access.available = true
        }
    }

    @Test
    fun `can't check when the switches are off`() {
        try {
            supervised = false
            assertEquals(FirstStepCheckCode.SWITCH_OFF, checker().check(recording).code)
            supervised = true
            recordAndReplay = false
            assertEquals(FirstStepCheckCode.SWITCH_OFF, checker().check(recording).code)
            assertEquals(0, access.captures)
        } finally {
            supervised = true
            recordAndReplay = true
        }
    }

    @Test
    fun `can't check a first step with no labelled tap target`() {
        val homeOnly = recording.copy(steps = listOf(RecordedStep(1, RecordedKind.HOME, "home")))
        val result = checker().check(homeOnly)
        assertEquals(FirstStepCheckCode.NO_TARGET, result.code)
        assertEquals(0, access.captures)
    }

    @Test
    fun `can't check when the dump is incomplete`() {
        access.next = CaptureResult.Ok(maps.copy(truncated = true))
        val result = checker().check(recording)
        assertEquals(FirstStepCheckCode.TRUNCATED, result.code)
        assertEquals(1, access.captures)
        assertTrue(access.performed.isEmpty())
    }

    @Test
    fun `can't check when the screen cannot be read`() {
        access.next = CaptureResult.Failed("offline")
        val result = checker().check(recording)
        assertEquals(FirstStepCheckCode.CAPTURE_FAILED, result.code)
        assertTrue("offline" !in result.message())
        assertEquals(1, access.captures)
        assertTrue(access.performed.isEmpty())
    }

    @Test
    fun `an OTP screen is Does not match without repeating the code`() {
        val otp = "847291"
        access.next = CaptureResult.Ok(otpScreen(otp))
        val check = checker()
        val result = check.check(recording)
        assertEquals(FirstStepCheckCode.SENSITIVE, result.code)
        assertNoLeak(result, check, otp, "verification code")
        assertNoSideEffects(check)
    }

    private fun assertNoSideEffects(check: FirstStepMatchCheck) {
        assertTrue(access.performed.isEmpty(), "check must not tap")
        assertEquals(0, modelRequests, "check must not ask a model")
        for (line in check.logLines) {
            assertTrue(line.startsWith("first-step check:"), line)
        }
    }

    private fun assertNoLeak(
        result: FirstStepCheckResult,
        check: FirstStepMatchCheck,
        vararg secrets: String,
    ) {
        val haystack = buildString {
            append(result.message())
            append(result.headline)
            append(result.reason)
            append(result.logLine())
            check.logLines.forEach { append(it) }
        }
        for (secret in secrets) {
            assertTrue(secret !in haystack, "leaked '$secret' in '$haystack'")
        }
    }

    private class FakeAccess(
        var available: Boolean = true,
        var next: CaptureResult,
    ) : PhoneScreenAccess {
        var captures: Int = 0
        val performed = mutableListOf<PhoneAction>()

        override fun isAvailable(): Boolean = available
        override fun unavailableMessage(): String = "offline"
        override fun capture(): CaptureResult {
            captures += 1
            return next
        }

        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
            performed += action
            return PerformResult.Ok("should not happen")
        }
    }

    companion object {
        private val maps: ScreenObservation = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Search" resource-id="com.example.maps:id/search" clickable="true"
                      class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )

        private val menu: ScreenObservation = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Menu" clickable="true" class="android.widget.Button"
                      package="com.example.maps" bounds="[10,10][90,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )

        private val otherApp: ScreenObservation = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.mail" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Inbox" clickable="true" class="android.widget.Button"
                      package="com.example.mail" bounds="[10,10][90,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )

        private fun passwordScreen(secret: String, card: String): ScreenObservation = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.mail" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Password" password="true" class="android.widget.EditText"
                      package="com.example.mail" bounds="[0,0][80,40]"/>
                <node text="$secret" class="android.widget.TextView" package="com.example.mail"
                      bounds="[0,40][80,60]"/>
                <node text="$card" class="android.widget.TextView" package="com.example.mail"
                      bounds="[0,60][80,80]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )

        private fun otpScreen(code: String): ScreenObservation = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.mail" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Enter verification code $code" class="android.widget.TextView"
                      package="com.example.mail" bounds="[0,0][80,40]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        )
    }
}

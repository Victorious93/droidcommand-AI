package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExpectedResultCheckTest {
    private var on = true
    private fun run() = ReplayRun(enabled = { on }, stepTimeoutMs = 10_000L, nowMs = { 1_000L })

    private fun screen(body: String, pkg: String = "com.example.maps"): ScreenObservation = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="$pkg" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
        $body
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    private val searchScreen = screen(
        """
            <node text="Search" resource-id="com.example.maps:id/search" clickable="true"
                  class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
        """.trimIndent(),
    )

    private val resultsScreen = screen(
        """
            <node text="Search" resource-id="com.example.maps:id/search" clickable="true"
                  class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
            <node text="Coffee results" content-desc="Results list" resource-id="com.example.maps:id/results"
                  class="android.widget.TextView" package="com.example.maps" bounds="[10,50][90,90]"/>
        """.trimIndent(),
    )

    private val tapSearch = RecordedStep(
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
    )

    private fun recording(vararg steps: RecordedStep) = PhoneRecording(
        id = "rec-1",
        name = "Open search",
        goal = "open search",
        createdAtMs = 1L,
        sourceRunId = "run-1",
        enabled = true,
        imported = false,
        steps = steps.toList(),
    )

    private val v1Json = """
        {
          "format": "droidcommand.recording",
          "version": 1,
          "id": "rec-1",
          "name": "Open search",
          "goal": "open search",
          "createdAtMs": 1700000000000,
          "sourceRunId": "run-1",
          "enabled": true,
          "imported": false,
          "steps": [
            {
              "index": 1,
              "kind": "tap",
              "reason": "search",
              "target": {
                "label": "Search",
                "text": "Search",
                "contentDescription": "",
                "resourceId": "com.example.maps:id/search",
                "className": "android.widget.Button",
                "packageName": "com.example.maps",
                "bounds": "[10,10][90,40]"
              },
              "beforeThumb": "",
              "afterThumb": ""
            },
            {
              "index": 2,
              "kind": "home",
              "reason": "done",
              "beforeThumb": "",
              "afterThumb": ""
            }
          ]
        }
    """.trimIndent()

    private fun withExpect(json: String, stepKind: String, expect: String): String {
        val marker = "\"kind\": \"$stepKind\","
        val at = json.indexOf(marker)
        assertTrue(at >= 0, "step $stepKind not found")
        val insertAt = json.indexOf("\"afterThumb\"", at)
        val end = json.indexOf('\n', insertAt)
        val line = json.substring(insertAt, end)
        val replaced = if (line.trimEnd().endsWith(",")) line else line + ","
        return json.substring(0, insertAt) + replaced + "\n      \"expect\": " + expect + json.substring(end)
    }

    // ---- codec ----

    @Test
    fun `v1 recording without expectations parses and re-encodes without an expect field`() {
        val parsed = RecordingCodec.parse(v1Json)
        val rec = assertIs<RecordingCodec.ParseResult.Ok>(parsed).recording
        assertEquals(1, rec.version)
        assertEquals(2, rec.steps.size)
        assertTrue(rec.steps.all { it.expect == null })
        val encoded = RecordingCodec.encode(rec)
        assertFalse(encoded.contains("expect"))
        val again = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(encoded)).recording
        assertEquals(rec, again)
    }

    @Test
    fun `v1 recording with an expected result round trips`() {
        val json = withExpect(
            v1Json,
            "tap",
            """{"text": "Coffee results", "resourceId": "com.example.maps:id/results", "packageName": "com.example.maps", "onMismatch": "stop"}""",
        )
        val rec = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(json)).recording
        val expect = assertNotNull(rec.steps[0].expect)
        assertEquals("Coffee results", expect.text)
        assertEquals("com.example.maps:id/results", expect.resourceId)
        assertEquals("com.example.maps", expect.packageName)
        assertEquals("stop", expect.onMismatch)
        assertNull(rec.steps[1].expect)
        val encoded = RecordingCodec.encode(rec)
        assertTrue(encoded.contains("\"expect\""))
        val again = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(encoded)).recording
        assertEquals(rec, again)
        assertTrue(rec.steps[0].summary().contains("then check: Coffee results"))
    }

    @Test
    fun `null expect is treated as no check`() {
        val json = withExpect(v1Json, "home", "null")
        val rec = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(json)).recording
        assertNull(rec.steps[1].expect)
    }

    @Test
    fun `import of a recording with expectations still starts off`() {
        val json = withExpect(v1Json, "home", """{"label": "Home screen"}""")
        val rec = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parseForImport(json, "rec-new")).recording
        assertFalse(rec.enabled)
        assertTrue(rec.imported)
        assertEquals("Home screen", rec.steps[1].expect?.label)
    }

    @Test
    fun `bad expectations are refused`() {
        val bad = listOf(
            "{}",
            """{"bounds": "[0,0][1,1]"}""",
            """{"text": "Ok", "onMismatch": "continue"}""",
            """{"text": "Ok", "onMismatch": "skip"}""",
            """{"packageName": "not a package"}""",
            """{"text": 5}""",
            """"Coffee results"""",
            """{"text": "password: hunter2secret"}""",
            """{"text": "4111 1111 1111 1111"}""",
            """{"label": "your verification code 123456"}""",
        )
        for (expect in bad) {
            val json = withExpect(v1Json, "tap", expect)
            val parsed = RecordingCodec.parse(json)
            assertIs<RecordingCodec.ParseResult.Rejected>(parsed, "should refuse $expect")
            assertFalse(parsed.reason.contains("hunter2secret"), "reason leaked a secret")
            assertFalse(parsed.reason.contains("4111"), "reason leaked a card number")
            assertFalse(parsed.reason.contains("123456"), "reason leaked a code")
        }
    }

    // ---- check ----

    @Test
    fun `matching post-step screen passes for each field`() {
        val checks = listOf(
            ExpectedResult(text = "Coffee results"),
            ExpectedResult(label = "Coffee results"),
            ExpectedResult(contentDescription = "Results list"),
            ExpectedResult(resourceId = "com.example.maps:id/results"),
            ExpectedResult(packageName = "com.example.maps"),
            ExpectedResult(text = "Coffee results", packageName = "com.example.maps"),
        )
        for (c in checks) {
            val result = ExpectedResultCheck.evaluate(c, resultsScreen)
            assertEquals(ExpectedResultCheck.Outcome.PASSED, result.outcome, "check $c")
        }
    }

    @Test
    fun `mismatching post-step screen is a mismatch with a redacted reason`() {
        val result = ExpectedResultCheck.evaluate(ExpectedResult(text = "Coffee results"), searchScreen)
        assertEquals(ExpectedResultCheck.Outcome.MISMATCH, result.outcome)
        assertEquals(ExpectedResultCheck.MISMATCH_REASON, result.reason)
        val wrongApp = ExpectedResultCheck.evaluate(ExpectedResult(packageName = "com.example.other"), resultsScreen)
        assertEquals(ExpectedResultCheck.Outcome.MISMATCH, wrongApp.outcome)
    }

    @Test
    fun `incomplete screen cannot be checked and fails closed`() {
        val truncated = resultsScreen.copy(truncated = true)
        val result = ExpectedResultCheck.evaluate(ExpectedResult(text = "Coffee results"), truncated)
        assertEquals(ExpectedResultCheck.Outcome.CANNOT_CHECK, result.outcome)
        assertFalse(result.passed)
        val empty = ExpectedResultCheck.evaluate(
            ExpectedResult(packageName = "com.example.maps"),
            resultsScreen.copy(elements = emptyList(), packageName = ""),
        )
        assertEquals(ExpectedResultCheck.Outcome.CANNOT_CHECK, empty.outcome)
        assertEquals(ExpectedResultCheck.Outcome.CANNOT_CHECK, ExpectedResultCheck.screenUnavailable().outcome)
    }

    @Test
    fun `sensitive screen is not confirmed and reasons never repeat screen text`() {
        val secret = screen(
            """
            <node text="Coffee results" class="android.widget.TextView" package="com.example.mail" bounds="[0,0][80,20]"/>
            <node text="hunter2secret" password="true" class="android.widget.EditText" package="com.example.mail" bounds="[0,20][80,40]"/>
            """.trimIndent(),
            pkg = "com.example.mail",
        )
        val result = ExpectedResultCheck.evaluate(ExpectedResult(text = "Coffee results"), secret)
        assertEquals(ExpectedResultCheck.Outcome.CANNOT_CHECK, result.outcome)
        assertEquals(ExpectedResultCheck.SENSITIVE_REASON, result.reason)
        assertFalse(result.reason.contains("hunter2secret"))
        assertFalse(result.logLine(1).contains("hunter2secret"))
        assertFalse(result.logLine(1).contains("Coffee"))

        val otp = screen(
            """
            <node text="Coffee results" class="android.widget.TextView" package="com.example.mail" bounds="[0,0][80,20]"/>
            <node text="Your verification code is 482913" class="android.widget.TextView" package="com.example.mail" bounds="[0,20][80,40]"/>
            """.trimIndent(),
            pkg = "com.example.mail",
        )
        val otpResult = ExpectedResultCheck.evaluate(ExpectedResult(text = "Coffee results"), otp)
        assertFalse(otpResult.passed)
        assertFalse(otpResult.reason.contains("482913"))
    }

    // ---- replay ----

    private fun startAndApproveFirst(s: ReplayRun, rec: PhoneRecording): PendingStep {
        assertIs<ReplayDecision.ShowSteps>(s.start(rec))
        assertEquals(ReplayDecision.ReadScreen, s.confirmPreview())
        val waiting = assertIs<AfterObservation.AwaitingApproval>(s.ingestObservation(searchScreen))
        assertIs<ApproveDecision.Run>(s.approve(waiting.pending.id))
        return waiting.pending
    }

    @Test
    fun `replay without expectations behaves as before`() {
        val rec = assertIs<RecordingCodec.ParseResult.Ok>(RecordingCodec.parse(v1Json)).recording
        val s = run()
        startAndApproveFirst(s, rec)
        assertEquals(ReplayDecision.ReadScreen, s.executed(true, "tapped"))
        assertFalse(s.awaitingExpectedResult)
        val home = assertIs<AfterObservation.AwaitingApproval>(s.ingestObservation(searchScreen))
        assertIs<PhoneAction.Home>(home.pending.action)
        assertIs<ApproveDecision.Run>(s.approve(home.pending.id))
        assertIs<ReplayDecision.Finished>(s.executed(true, "home"))
        assertNull(s.lastExpectedResult)
    }

    @Test
    fun `matching expected result lets replay continue and still asks for approval`() {
        val rec = recording(
            tapSearch.copy(expect = ExpectedResult(text = "Coffee results")),
            RecordedStep(index = 2, kind = RecordedKind.HOME, reason = "home"),
        )
        val s = run()
        startAndApproveFirst(s, rec)
        assertEquals(ReplayDecision.ReadScreen, s.executed(true, "tapped"))
        assertTrue(s.awaitingExpectedResult)
        val home = assertIs<AfterObservation.AwaitingApproval>(s.ingestObservation(resultsScreen))
        assertIs<PhoneAction.Home>(home.pending.action)
        assertEquals(ExpectedResultCheck.Outcome.PASSED, s.lastExpectedResult?.outcome)
        assertIs<ReplayState.AwaitingApproval>(s.state)
        assertIs<ApproveDecision.Run>(s.approve(home.pending.id))
        assertIs<ReplayDecision.Finished>(s.executed(true, "home"))
    }

    @Test
    fun `expected result on the last step is checked before finishing`() {
        val rec = recording(tapSearch.copy(expect = ExpectedResult(resourceId = "com.example.maps:id/results")))
        val s = run()
        startAndApproveFirst(s, rec)
        assertEquals(ReplayDecision.ReadScreen, s.executed(true, "tapped"))
        assertTrue(s.awaitingExpectedResult)
        val after = s.ingestObservation(resultsScreen)
        assertIs<AfterObservation.LimitReached>(after)
        assertIs<ReplayState.Done>(s.state)

        val s2 = run()
        startAndApproveFirst(s2, rec)
        s2.executed(true, "tapped")
        val miss = s2.ingestObservation(searchScreen)
        assertIs<AfterObservation.HandBack>(miss)
        assertIs<ReplayState.Mismatch>(s2.state)
        assertEquals(ExpectedResultCheck.MISMATCH_REASON, miss.reason)
    }

    @Test
    fun `mismatching expected result stops replay before the next step is offered`() {
        val rec = recording(
            tapSearch.copy(expect = ExpectedResult(text = "Coffee results")),
            RecordedStep(index = 2, kind = RecordedKind.TAP, reason = "again", target = tapSearch.target),
        )
        val s = run()
        startAndApproveFirst(s, rec)
        s.executed(true, "tapped")
        val after = s.ingestObservation(searchScreen)
        val handBack = assertIs<AfterObservation.HandBack>(after)
        assertEquals(ExpectedResultCheck.MISMATCH_REASON, handBack.reason)
        assertIs<ReplayState.Mismatch>(s.state)
        assertNull(s.pending)
        assertEquals(1, s.stepsTaken)
        assertIs<ApproveDecision.Denied>(s.approve("replay-step-2"))
        assertIs<AfterObservation.Stopped>(s.ingestObservation(resultsScreen))
    }

    @Test
    fun `sensitive post-step screen stops replay with a redacted reason`() {
        val secret = screen(
            """
            <node text="Coffee results" class="android.widget.TextView" package="com.example.mail" bounds="[0,0][80,20]"/>
            <node text="hunter2secret" password="true" class="android.widget.EditText" package="com.example.mail" bounds="[0,20][80,40]"/>
            """.trimIndent(),
            pkg = "com.example.mail",
        )
        val rec = recording(
            tapSearch.copy(expect = ExpectedResult(text = "Coffee results")),
            RecordedStep(index = 2, kind = RecordedKind.HOME, reason = "home"),
        )
        val s = run()
        startAndApproveFirst(s, rec)
        s.executed(true, "tapped")
        val after = assertIs<AfterObservation.HandBack>(s.ingestObservation(secret))
        assertEquals(ExpectedResultCheck.SENSITIVE_REASON, after.reason)
        assertFalse(after.reason.contains("hunter2secret"))
        assertNull(s.pending)
    }

    @Test
    fun `missing screen access after a checked step fails closed`() {
        val rec = recording(tapSearch.copy(expect = ExpectedResult(text = "Coffee results")))
        val s = run()
        startAndApproveFirst(s, rec)
        s.executed(true, "tapped")
        assertTrue(s.awaitingExpectedResult)
        val stopped = s.screenUnavailable("Screen access is off.")
        assertIs<ReplayDecision.Stopped>(stopped)
        assertEquals(ExpectedResultCheck.NO_ACCESS_REASON, stopped.reason)
        assertIs<ReplayState.Mismatch>(s.state)
        assertEquals(ExpectedResultCheck.Outcome.CANNOT_CHECK, s.lastExpectedResult?.outcome)
        assertIs<AfterObservation.Stopped>(s.ingestObservation(resultsScreen))
    }

    @Test
    fun `missing screen access without a pending check keeps the old stop reason`() {
        val s = run()
        startAndApproveFirst(s, recording(tapSearch, RecordedStep(index = 2, kind = RecordedKind.HOME, reason = "home")))
        s.executed(true, "tapped")
        val stopped = s.screenUnavailable("Screen access is off.")
        assertIs<ReplayDecision.Stopped>(stopped)
        assertEquals("Screen access is off.", stopped.reason)
    }

    @Test
    fun `truncated post-step screen fails closed`() {
        val rec = recording(tapSearch.copy(expect = ExpectedResult(text = "Coffee results")))
        val s = run()
        startAndApproveFirst(s, rec)
        s.executed(true, "tapped")
        val after = s.ingestObservation(resultsScreen.copy(truncated = true))
        assertIs<AfterObservation.HandBack>(after)
        assertNull(s.pending)
        assertFalse(s.state is ReplayState.Done)
    }

    @Test
    fun `a failed step does not start an expected-result check`() {
        val rec = recording(tapSearch.copy(expect = ExpectedResult(text = "Coffee results")))
        val s = run()
        startAndApproveFirst(s, rec)
        assertIs<ReplayDecision.Stopped>(s.executed(false, "tap failed"))
        assertFalse(s.awaitingExpectedResult)
    }

    @Test
    fun `expected results never skip per-step approval`() {
        val rec = recording(tapSearch.copy(expect = ExpectedResult(text = "Search")))
        val s = run()
        s.start(rec)
        s.confirmPreview()
        val waiting = assertIs<AfterObservation.AwaitingApproval>(s.ingestObservation(searchScreen))
        assertIs<ReplayState.AwaitingApproval>(s.state)
        assertIs<ApproveDecision.Denied>(s.approve("wrong"))
        assertEquals(waiting.pending.id, s.pending?.id)
    }

    @Test
    fun `turning the switch off still refuses replay of a recording with expectations`() {
        on = false
        val denied = run().start(recording(tapSearch.copy(expect = ExpectedResult(text = "Search"))))
        assertIs<ReplayDecision.Denied>(denied)
    }
}

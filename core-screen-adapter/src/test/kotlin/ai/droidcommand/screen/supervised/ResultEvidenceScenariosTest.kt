package ai.droidcommand.screen.supervised

import ai.droidcommand.screen.supervised.ResultEvidence.Reading
import ai.droidcommand.screen.supervised.ResultEvidence.Receipt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The verification cases named at the end of Pilot roadmap P0 ("a wrong storage figure, a stale screen, a delayed
 * receipt and a successful tap with no state change"), written as end-to-end outcomes of [ResultEvidence],
 * [ExpectedResultCheck] and [StepOutcome]. Pure JVM; no device, no screen, no retries.
 */
class ResultEvidenceScenariosTest {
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
            <node text="Coffee results" resource-id="com.example.maps:id/results"
                  class="android.widget.TextView" package="com.example.maps" bounds="[10,50][90,90]"/>
        """.trimIndent(),
    )

    private val expectResults = ExpectedResult(text = "Coffee results", packageName = "com.example.maps")

    private fun afterTap(observation: ScreenObservation?): StepOutcome = StepOutcome.afterExecution(
        executed = true,
        check = observation?.let { ExpectedResultCheck.evaluate(expectResults, it) } ?: ExpectedResultCheck.screenUnavailable(),
    )

    @Test fun wrongStorageFigureIsFailedNotVerified() {
        val claim = "12.5"
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.value(true, "free_storage", claim, "GB", Reading("free_storage", "12.5", "GB")))
        val wrong = ResultEvidence.value(true, "free_storage", claim, "GB", Reading("free_storage", "8.1", "GB"))
        assertEquals(StepOutcome.FAILED, wrong)
        assertFalse(wrong.confirmed)
    }

    @Test fun storageFigureFromAnotherFieldOrUnitIsNeverProof() {
        // Same number, but the total instead of the free space: not what the claim was about.
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.value(true, "free_storage", "12.5", "GB", Reading("total_storage", "12.5", "GB")))
        // GB against GiB is not converted, so it neither proves nor disproves the claim.
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.value(true, "free_storage", "12.5", "GB", Reading("free_storage", "12.5", "GiB")))
        // A stale reading that carries no unit cannot back a claim that has one.
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.value(true, "free_storage", "12.5", "GB", Reading("free_storage", "12.5", null)))
    }

    @Test fun staleScreenFromAnotherAppDoesNotVerifyATap() {
        val stale = screen(
            """<node text="Coffee results" class="android.widget.TextView" package="com.other.app" bounds="[10,50][90,90]"/>""",
            pkg = "com.other.app",
        )
        val outcome = afterTap(stale)
        assertEquals(StepOutcome.FAILED, outcome)
        assertFalse(outcome.confirmed)
    }

    @Test fun unreadableOrMissingScreenStaysUnverified() {
        assertEquals(StepOutcome.UNVERIFIED, afterTap(null))
        assertEquals(StepOutcome.UNVERIFIED, afterTap(ScreenObservation(packageName = "", elements = emptyList(), rawXml = "")))
    }

    @Test fun successfulTapWithNoStateChangeIsNotVerified() {
        // The executor reported the tap ran, but the screen after it is the same search screen.
        val unchanged = afterTap(searchScreen)
        assertEquals(StepOutcome.FAILED, unchanged)
        assertFalse(unchanged.confirmed)
        // Only the changed screen verifies it.
        assertEquals(StepOutcome.VERIFIED, afterTap(resultsScreen))
    }

    @Test fun anExecutedStepWithNoExpectedResultIsOnlyExecuted() {
        val outcome = StepOutcome.afterExecution(true, null)
        assertEquals(StepOutcome.EXECUTED, outcome)
        assertFalse(outcome.confirmed)
    }

    @Test fun delayedReceiptStaysUnverifiedUntilItArrivesAndIsNeverAFailure() {
        val sent = "msg-42"
        val early = ResultEvidence.delivery(true, sent, null)
        assertEquals(StepOutcome.UNVERIFIED, early)
        assertFalse(early.confirmed)
        // A receipt for an earlier message does not stand in for this one.
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.delivery(true, sent, Receipt("msg-41", true)))
        // The matching receipt, when it arrives, verifies it without anything being resent.
        assertTrue(ResultEvidence.delivery(true, sent, Receipt(sent, true)).confirmed)
        assertEquals(StepOutcome.FAILED, ResultEvidence.delivery(true, sent, Receipt(sent, false)))
    }

    @Test fun anExecutorFailureWinsOverEveryReading() {
        assertEquals(StepOutcome.FAILED, ResultEvidence.value(false, "f", "1", null, Reading("f", "1", null)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.delivery(false, "m", Receipt("m", true)))
        assertEquals(StepOutcome.FAILED, StepOutcome.afterExecution(false, ExpectedResultCheck.evaluate(expectResults, resultsScreen)))
    }
}

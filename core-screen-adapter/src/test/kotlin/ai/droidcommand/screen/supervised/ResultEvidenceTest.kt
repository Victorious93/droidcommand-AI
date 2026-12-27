package ai.droidcommand.screen.supervised

import ai.droidcommand.screen.supervised.ResultEvidence.FileState
import ai.droidcommand.screen.supervised.ResultEvidence.Foreground
import ai.droidcommand.screen.supervised.ResultEvidence.Installed
import ai.droidcommand.screen.supervised.ResultEvidence.Receipt
import kotlin.test.Test
import kotlin.test.assertEquals

class ResultEvidenceTest {
    @Test fun launchMatchesPackageAndProfile() {
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.launch(true, "a.b", 0, Foreground("a.b", 0)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.launch(true, "a.b", 0, Foreground("a.b", 10)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.launch(true, "a.b", 0, Foreground("c.d", 0)))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.launch(true, "a.b", 0, null))
        assertEquals(StepOutcome.FAILED, ResultEvidence.launch(false, "a.b", 0, Foreground("a.b", 0)))
    }

    @Test fun installChecksPackageAndVersion() {
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.install(true, "p", 5, Installed("p", 5)))
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.install(true, "p", null, Installed("p", 9)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.install(true, "p", 5, Installed("p", 4)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.install(true, "p", 5, Installed("q", 5)))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.install(true, "p", 5, null))
    }

    @Test fun transferNeedsDestinationAndProof() {
        val ok = FileState("/d/x", 100, "ABC")
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.transfer(true, "/d/x", 100, "abc", ok))
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.transfer(true, "/d/x", 100, null, ok))
        assertEquals(StepOutcome.FAILED, ResultEvidence.transfer(true, "/d/x", 101, null, ok))
        assertEquals(StepOutcome.FAILED, ResultEvidence.transfer(true, "/d/y", 100, null, ok))
        assertEquals(StepOutcome.FAILED, ResultEvidence.transfer(true, "/d/x", null, "zzz", ok))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.transfer(true, "/d/x", null, null, ok))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.transfer(true, "/d/x", 100, "abc", FileState("/d/x", 100)))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.transfer(true, "/d/x", 100, null, null))
    }

    @Test fun deliveryNeedsMatchingReceipt() {
        assertEquals(StepOutcome.VERIFIED, ResultEvidence.delivery(true, "m1", Receipt("m1", true)))
        assertEquals(StepOutcome.FAILED, ResultEvidence.delivery(true, "m1", Receipt("m1", false)))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.delivery(true, "m1", Receipt("m2", true)))
        assertEquals(StepOutcome.UNVERIFIED, ResultEvidence.delivery(true, "m1", null))
        assertEquals(StepOutcome.FAILED, ResultEvidence.delivery(false, "m1", Receipt("m1", true)))
    }
}

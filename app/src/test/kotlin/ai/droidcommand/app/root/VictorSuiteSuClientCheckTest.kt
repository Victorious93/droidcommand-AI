package ai.droidcommand.app.root

import ai.droidcommand.fleet.worker.BrokerOneShot.Outcome
import ai.droidcommand.root.SuClientFamily
import org.junit.Assert.assertEquals
import org.junit.Test

class VictorSuiteSuClientCheckTest {
    private fun report(o: Outcome) = VictorSuiteSuClientCheck.toReport(o)

    @Test fun aCleanReplyIsParsed() {
        val r = report(Outcome.Exited(0, "27.0:MAGISKSU\n", false))
        assertEquals(SuClientFamily.MAGISK, r.family)
        assertEquals("27.0", r.version)
    }

    @Test fun everyOtherOutcomeIsUnavailableWithAReason() {
        assertEquals("su -v exited with status 1", report(Outcome.Exited(1, "", false)).reason)
        assertEquals(SuClientFamily.UNAVAILABLE, report(Outcome.Exited(0, "x", true)).family)
        assertEquals("su -v gave no reply", report(Outcome.Exited(0, "", false)).reason)
        assertEquals("VictorSuite: not installed", report(Outcome.NotRun("VictorSuite: not installed")).reason)
        assertEquals("it was declined in VictorSuite", report(Outcome.Declined(null)).reason)
        assertEquals("VictorSuite got no answer in time", report(Outcome.TimedOut).reason)
    }
}

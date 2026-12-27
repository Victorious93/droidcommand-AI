package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StepOutcomeTest {
    private fun result(o: ExpectedResultCheck.Outcome) = ExpectedResultCheck.Result(o, "")

    @Test fun executedWithoutCheckIsOnlyExecuted() {
        val o = StepOutcome.afterExecution(true, null)
        assertEquals(StepOutcome.EXECUTED, o)
        assertFalse(o.confirmed)
    }

    @Test fun passedCheckIsVerified() {
        val o = StepOutcome.afterExecution(true, result(ExpectedResultCheck.Outcome.PASSED))
        assertEquals(StepOutcome.VERIFIED, o)
        assertTrue(o.confirmed)
    }

    @Test fun mismatchIsFailed() {
        assertEquals(StepOutcome.FAILED, StepOutcome.afterExecution(true, result(ExpectedResultCheck.Outcome.MISMATCH)))
    }

    @Test fun unreadableScreenStaysUnverified() {
        val o = StepOutcome.afterExecution(true, ExpectedResultCheck.screenUnavailable())
        assertEquals(StepOutcome.UNVERIFIED, o)
        assertFalse(o.confirmed)
    }

    @Test fun executorFailureIsFailedEvenIfACheckPassed() {
        assertEquals(StepOutcome.FAILED, StepOutcome.afterExecution(false, result(ExpectedResultCheck.Outcome.PASSED)))
    }

    @Test fun beforeDispatchStates() {
        assertEquals(StepOutcome.CANCELLED, StepOutcome.beforeDispatch(true))
        assertEquals(StepOutcome.ATTEMPTED, StepOutcome.beforeDispatch(false))
    }

    @Test fun onlyVerifiedIsConfirmed() {
        assertEquals(listOf(StepOutcome.VERIFIED), StepOutcome.values().filter { it.confirmed })
    }
}

package ai.droidcommand.fleet.worker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BrokerOneShotTest {
    /** A broker that answers like VictorSuite: checks the binding, then plays [script] on the listener. */
    private class FakeBroker(
        private val status: BrokerStatus,
        private val reject: BrokerOpen.Rejected? = null,
        private val script: (BrokerRequest, BrokerListener) -> Unit = { _, _ -> },
    ) : ShellBrokerClient {
        val opened = ArrayList<BrokerRequest>()
        val closed = ArrayList<String>()
        override fun status() = status
        override fun open(req: BrokerRequest, listener: BrokerListener): BrokerOpen {
            opened += req
            reject?.let { return it }
            Thread { script(req, listener) }.start()
            return BrokerOpen.Accepted
        }
        override fun input(sessionId: String, data: ByteArray) = Unit
        override fun resize(sessionId: String, cols: Int, rows: Int) = Unit
        override fun signal(sessionId: String, name: String) = Unit
        override fun close(sessionId: String, reason: String) {
            closed += sessionId
        }
    }

    private var n = 0
    private fun runner(b: FakeBroker) = BrokerOneShot(b, clock = { 1_000L }, newId = { "id${n++}" })

    private fun approveAndRun(out: String, status: Int) = { req: BrokerRequest, l: BrokerListener ->
        l.onState("awaiting_approval", null, null)
        l.onState("open", null, req.binding)
        l.onOutput(out.toByteArray(), "stdout")
        l.onOutput("ignored".toByteArray(), "stderr")
        l.onExit(status)
        l.onState("closed", "command finished", null)
    }

    @Test fun aRootCommandRunsOnlyThroughTheBrokerWithAMatchingBinding() {
        val b = FakeBroker(BrokerStatus.ready(root = true), script = approveAndRun("27.0:MAGISKSU\n", 0))
        val o = runner(b).run("su -v", "root", waitMillis = 5_000)
        assertEquals(BrokerOneShot.Outcome.Exited(0, "27.0:MAGISKSU\n", false), o)
        val req = b.opened.single()
        assertEquals("oneshot", req.mode)
        assertEquals("root", req.privilege)
        assertEquals("su -v", req.command)
        assertEquals(6_000L, req.expiresMs)
        assertEquals(LiveProtocol.terminalBindingHash(req.sessionId, req.target, req.peer, "root", "oneshot", "su -v", req.nonce), req.binding)
        assertTrue(req.sessionId.startsWith("local-"))
    }

    @Test fun nothingRunsWhenVictorSuiteIsNotReadyOrRootIsNotGranted() {
        val missing = FakeBroker(BrokerStatus.of("not_installed", "VictorSuite is not installed"))
        assertEquals(BrokerOneShot.Outcome.NotRun("VictorSuite: not installed — VictorSuite is not installed"), runner(missing).run("su -v", "root"))
        assertTrue(missing.opened.isEmpty())
        val noRoot = FakeBroker(BrokerStatus.ready(root = false))
        assertIs<BrokerOneShot.Outcome.NotRun>(runner(noRoot).run("su -v", "root"))
        assertTrue(noRoot.opened.isEmpty())
    }

    @Test fun aRefusalADeclineAndASilenceAreReportedNotRetried() {
        val refused = FakeBroker(BrokerStatus.ready(true), reject = BrokerOpen.Rejected("privilege_not_granted", "privilege not granted"))
        assertEquals(BrokerOneShot.Outcome.NotRun("VictorSuite refused: privilege not granted"), runner(refused).run("su -v", "root"))
        assertEquals(1, refused.opened.size)

        val declined = FakeBroker(BrokerStatus.ready(true), script = { _, l -> l.onState("denied", "the owner declined", null) })
        assertEquals(BrokerOneShot.Outcome.Declined("the owner declined"), runner(declined).run("su -v", "root", waitMillis = 5_000))

        val silent = FakeBroker(BrokerStatus.ready(true))
        assertEquals(BrokerOneShot.Outcome.TimedOut, runner(silent).run("su -v", "root", waitMillis = 50))
        assertEquals(1, silent.closed.size)
    }

    @Test fun aChangedApprovalIsRefusedAndOutputIsCapped() {
        val swapped = FakeBroker(BrokerStatus.ready(true), script = { _, l -> l.onState("open", null, "not-the-binding") })
        assertIs<BrokerOneShot.Outcome.NotRun>(runner(swapped).run("su -v", "root", waitMillis = 5_000))
        assertEquals(1, swapped.closed.size)

        val long = FakeBroker(BrokerStatus.ready(true), script = approveAndRun("x".repeat(50), 0))
        assertEquals(BrokerOneShot.Outcome.Exited(0, "x".repeat(10), true), runner(long).run("su -v", "root", waitMillis = 5_000, maxStdoutChars = 10))
    }
}

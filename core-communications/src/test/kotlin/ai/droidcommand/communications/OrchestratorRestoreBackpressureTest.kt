package ai.droidcommand.communications

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Backpressure and de-duplication after a restore. Tests only: pins current behaviour, no behaviour change.
 * Synthetic: a fake model that blocks on a latch, no device and no real inference.
 */
class OrchestratorRestoreBackpressureTest {
    private val pool = Executors.newFixedThreadPool(2)
    private val handled = CopyOnWriteArrayList<String>()
    private val gate = CountDownLatch(1)

    private fun orchestrator(cap: Int) = ConversationOrchestrator(pool, 1, {
        gate.await(5, TimeUnit.SECONDS)
        handled.add(it.message.messageId)
        TurnResult(null)
    }, { _, _ -> }, queueCap = cap)

    private fun msg(id: String) = InboundMessage("c", id, "x", 0)

    private fun waitFor(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) Thread.sleep(5)
    }

    @Test fun aRestoredQueueAtTheCapStillRefusesNewMessagesAndLosesNothing() {
        val o = orchestrator(cap = 2)
        // An older build (or a larger cap) saved three waiting messages; restore does not drop any of them.
        o.restore(listOf(LaneSnapshot("c", listOf("m1", "m2", "m3"), listOf(msg("m1"), msg("m2"), msg("m3")), emptyList(), false)))
        waitFor { o.queueStatus().any { it.processing } }
        // m1 is running, so two wait: at the cap. A new message is refused, not queued.
        assertEquals(Submit.REJECTED_FULL, o.submit(msg("m4")))
        gate.countDown()
        waitFor { handled.size == 3 }
        Thread.sleep(50)
        assertEquals(listOf("m1", "m2", "m3"), handled.toList(), "every restored message ran once, in order")
        assertTrue("m4" !in handled, "a refused message must not run")
        // A refused message is not remembered as seen, so the sender can offer it again once there is room.
        assertEquals(Submit.ACCEPTED, o.submit(msg("m4")))
        waitFor { handled.size == 4 }
        assertEquals("m4", handled.last())
        pool.shutdown()
    }

    @Test fun aRestoredWaitingMessageIsNotAcceptedAgainWhenTheSenderResendsIt() {
        val o = orchestrator(cap = 10)
        o.restore(listOf(LaneSnapshot("c", listOf("m1", "m2"), listOf(msg("m1"), msg("m2")), emptyList(), true)))
        assertEquals(Submit.DUPLICATE, o.submit(msg("m1")), "a resend of a saved waiting message must not queue it twice")
        assertEquals(Submit.DUPLICATE, o.submit(msg("m2")))
        assertEquals(listOf("m1", "m2"), o.snapshot().single().pending.map { it.messageId })
        gate.countDown()
        pool.shutdown()
    }
}

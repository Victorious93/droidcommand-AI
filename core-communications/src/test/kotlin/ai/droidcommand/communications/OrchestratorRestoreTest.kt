package ai.droidcommand.communications

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A restored snapshot keeps the owner's pause and the emergency stop. Tests only: pins current behaviour,
 * no behaviour change. Synthetic: a fake model, no device and no real inference.
 */
class OrchestratorRestoreTest {
    private val pool = Executors.newFixedThreadPool(2)
    private val handled = CopyOnWriteArrayList<String>()
    private val delivered = CopyOnWriteArrayList<String>()

    private fun orchestrator() = ConversationOrchestrator(pool, 2, {
        handled.add(it.message.messageId)
        TurnResult("re:${it.message.messageId}")
    }, { _, t -> delivered.add(t) })

    private fun snapshotOf(vararg ids: String, paused: Boolean) =
        listOf(LaneSnapshot("c", listOf("old"), ids.map { InboundMessage("c", it, "x", 0) }, listOf("fact"), paused))

    private fun waitFor(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) Thread.sleep(5)
    }

    @Test fun aPausedConversationStaysPausedAfterARestartAndKeepsItsQueue() {
        val o = orchestrator()
        o.restore(snapshotOf("m1", "m2", paused = true))
        Thread.sleep(100)
        assertTrue(handled.isEmpty(), "a paused lane ran after restore: $handled")
        assertTrue(delivered.isEmpty(), "a reply was delivered for a paused lane")
        assertEquals(listOf(ConversationQueueStatus("c", 2, false, true)), o.queueStatus())
        assertEquals(Submit.REJECTED_PAUSED, o.submit(InboundMessage("c", "m3", "x", 0)))
        o.resume("c")
        waitFor { handled.size == 2 }
        Thread.sleep(50)
        assertEquals(listOf("m1", "m2"), handled.toList(), "resume runs the saved queue once, in order")
        pool.shutdown()
    }

    @Test fun aStoppedOrchestratorRunsNothingFromARestoredSnapshotAndKeepsItQueued() {
        val o = orchestrator()
        o.stopAll()
        o.restore(snapshotOf("m1", paused = false))
        Thread.sleep(100)
        assertTrue(handled.isEmpty(), "a stopped orchestrator ran restored work: $handled")
        assertTrue(delivered.isEmpty())
        assertEquals(listOf("m1"), o.snapshot().single().pending.map { it.messageId }, "still saved for the next snapshot")
        assertEquals(Submit.REJECTED_STOPPED, o.submit(InboundMessage("c", "m2", "x", 0)))
        pool.shutdown()
    }
}

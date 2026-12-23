package ai.droidcommand.app.ui.chat

import ai.droidcommand.activity.ActivityActor
import ai.droidcommand.activity.ActivityKind
import ai.droidcommand.activity.InMemoryActivityLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LazyTurnRunTest {
    private val log = InMemoryActivityLog()
    private val actor = ActivityActor("chat:assistant:a1", "Coder")

    @Test
    fun `a turn without a tool call records nothing`() {
        val turn = LazyTurnRun()
        turn.open(actor, log)
        var ended = false
        turn.end { ended = true }
        assertTrue(log.snapshot().isEmpty())
        assertTrue(!ended)
    }

    @Test
    fun `the first ask starts one run, later asks reuse it, and end finishes it once`() {
        val turn = LazyTurnRun()
        turn.open(actor, log)
        val first = turn.current()!!
        assertSame(first, turn.current())
        turn.end { it.finish("Replied") }
        turn.end { error("ended twice") }
        assertEquals(listOf(ActivityKind.RUN_STARTED, ActivityKind.RUN_FINISHED), log.snapshot().map { it.kind })
        assertNull(turn.current(), "nothing between turns")
    }

    @Test
    fun `a turn opened without an actor never starts a run, and a failing finish is swallowed`() {
        val turn = LazyTurnRun()
        turn.open(null, log)
        assertNull(turn.current())
        turn.open(actor, log)
        turn.current()
        turn.end { error("broke") }
        assertEquals(1, log.snapshot().size)
    }
}

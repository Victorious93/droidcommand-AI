package ai.droidcommand.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatQueueTest {
    private fun q(vararg texts: String) = texts.mapIndexed { i, t -> QueuedMessage(i.toLong(), t) }

    @Test
    fun `messages are kept in typed order, trimmed, and blanks are ignored`() {
        var queue = ChatQueue.add(emptyList(), 1, "  first ")
        queue = ChatQueue.add(queue, 2, "second")
        queue = ChatQueue.add(queue, 3, "   ")
        assertEquals(listOf("first", "second"), queue.map { it.text })
    }

    @Test
    fun `at most five wait and a sixth is refused`() {
        val full = q("a", "b", "c", "d", "e")
        assertFalse(ChatQueue.hasRoom(full))
        assertEquals(full, ChatQueue.add(full, 9, "f"))
        assertTrue(ChatQueue.hasRoom(q("a")))
    }

    @Test
    fun `next goes only when idle and not paused`() {
        val queue = q("a", "b")
        assertEquals(QueuedMessage(0, "a") to q("a", "b").drop(1), ChatQueue.next(queue, sending = false, paused = false))
        assertNull(ChatQueue.next(queue, sending = true, paused = false).first)
        assertNull(ChatQueue.next(queue, sending = false, paused = true).first)
        assertEquals(queue, ChatQueue.next(queue, sending = false, paused = true).second)
        assertNull(ChatQueue.next(emptyList(), sending = false, paused = false).first)
    }

    @Test
    fun `a failed or stopped turn pauses a waiting queue, a reply does not`() {
        assertTrue(ChatQueue.pausesAfter(replied = false, queue = q("a")))
        assertFalse(ChatQueue.pausesAfter(replied = true, queue = q("a")))
        assertFalse(ChatQueue.pausesAfter(replied = false, queue = emptyList()))
    }

    @Test
    fun `remove drops only the chosen message`() {
        assertEquals(listOf("a", "c"), ChatQueue.remove(q("a", "b", "c"), 1).map { it.text })
    }
}

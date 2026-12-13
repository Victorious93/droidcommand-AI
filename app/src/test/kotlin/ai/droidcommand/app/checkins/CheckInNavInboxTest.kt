package ai.droidcommand.app.checkins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckInNavInboxTest {
    @Test
    fun `a note id is offered once then consumed`() {
        CheckInNavInbox.consume()
        CheckInNavInbox.offer("  note-1  ")
        assertEquals("note-1", CheckInNavInbox.state.value)
        assertEquals("note-1", CheckInNavInbox.consume())
        assertNull(CheckInNavInbox.consume())
        assertNull(CheckInNavInbox.state.value)
    }

    @Test
    fun `a blank id is ignored`() {
        CheckInNavInbox.consume()
        CheckInNavInbox.offer("   ")
        assertNull(CheckInNavInbox.state.value)
    }
}

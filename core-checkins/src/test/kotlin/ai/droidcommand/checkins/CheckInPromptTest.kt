package ai.droidcommand.checkins

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckInPromptTest {
    @Test
    fun `the wrapped prompt tells the model it has no tools and must not act`() {
        val wrapped = CheckInPrompt.wrap("Summarize anything new in my fleet repos")
        assertTrue(wrapped.startsWith(CheckInPrompt.SYSTEM))
        assertTrue(wrapped.contains("Summarize anything new in my fleet repos"))
        assertTrue(wrapped.contains("You have no tools."))
        assertFalse(wrapped.contains("You may call tools"))
        assertFalse(wrapped.contains("tool_call"))
    }
}

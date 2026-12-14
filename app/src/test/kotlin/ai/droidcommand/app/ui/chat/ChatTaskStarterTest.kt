package ai.droidcommand.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatTaskStarterTest {
    @Test
    fun templatesAreOriginalDistinctAndEditable() {
        assertEquals(4, ChatTaskStarter.entries.map { it.label }.distinct().size)
        ChatTaskStarter.entries.forEach { starter ->
            val draft = fillBlankChatDraft("", starter)
            assertEquals(starter.prompt, draft)
            assertTrue(draft.length <= 500 && draft.endsWith(":"))
        }
    }

    @Test
    fun taskStarterNeverReplacesATypedDraft() {
        for (starter in ChatTaskStarter.entries) {
            assertEquals(" Keep this private draft  ", fillBlankChatDraft(" Keep this private draft  ", starter))
            assertEquals(starter.prompt, fillBlankChatDraft("  ", starter))
        }
    }
}

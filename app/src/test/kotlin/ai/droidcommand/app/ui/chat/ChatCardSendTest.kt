package ai.droidcommand.app.ui.chat

import ai.droidcommand.generatedui.AnswerCardDispatch
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ChatCardSendTest {
    @Test
    fun `answer cards stay off until the Settings switch is on`() {
        assertFalse(ChatUiState().generatedUiEnabled)
    }

    @Test
    fun `a card tap cannot become a slash command or a send when the switch is off`() {
        assertNull(AnswerCardDispatch.chatReply(enabled = false, text = "Yes"))
        assertNull(AnswerCardDispatch.chatReply(enabled = true, text = "/claude approve this"))
    }
}

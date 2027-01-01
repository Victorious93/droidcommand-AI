package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelRequestTest {
    @Test
    fun boundsSingleTurnAndNeverOffersTools() {
        assertNull(panelRequest("  "))
        assertNull(panelRequest("x".repeat(2001)))
        val request = requireNotNull(panelRequest("x".repeat(2000)))
        assertTrue(request.tools.isEmpty())
        assertEquals(1, request.messages.size)
        assertEquals(384, request.maxOutputTokens)
    }

    @Test
    fun followUpsKeepOnlyThreeBoundedPairsAndTheCurrentQuestion() {
        val history = (1..4).map { PanelTurn("q$it", "a$it") }
        val request = requireNotNull(panelRequest("  next  ", history))
        assertEquals(listOf("q2", "a2", "q3", "a3", "q4", "a4", "next"), request.messages.map { it.content })
        assertEquals(listOf(Role.USER, Role.ASSISTANT, Role.USER, Role.ASSISTANT, Role.USER, Role.ASSISTANT, Role.USER), request.messages.map { it.role })
        val long = requireNotNull(panelRequest("next", listOf(PanelTurn("x".repeat(2000), "a".repeat(5000)))))
        assertEquals(listOf(1000, 1500, 4), long.messages.map { it.content.length })
        assertTrue(request.tools.isEmpty())
        assertEquals(1, requireNotNull(panelRequest("new chat")).messages.size)
    }
}

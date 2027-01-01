package ai.droidcommand.app.ui.chat

import ai.droidcommand.agent.Role
import ai.droidcommand.config.Demonstration
import ai.droidcommand.config.MemoryTopic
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

    @Test
    fun oneReviewedNoteStaysInASingleToolFreeUserTurn() {
        val marker = "private note about the project"
        val question = "What is my focus?"
        val request = requireNotNull(memoryRequest(question, MemoryTopic.PROJECT, marker))
        assertTrue(request.tools.isEmpty())
        assertEquals(Role.USER, request.messages.single().role)
        assertTrue(marker in request.messages.single().content)
        assertTrue(request.messages.single().content.endsWith(question))
        assertTrue(marker !in request.systemPrompt.orEmpty())
        assertNull(memoryRequest(" ", MemoryTopic.ABOUT, marker))
        assertNull(memoryRequest("hi", MemoryTopic.ABOUT, "x".repeat(481)))
        val ordinary = requireNotNull(panelRequest(question))
        assertEquals(question, ordinary.messages.single().content)
    }

    @Test
    fun rehearsalIsAnIsolatedTextOnlyTurn() {
        val sample = Demonstration("Inspect a change", "Diff", "Read it\nCheck CI", "Summary", "Ask if tests are missing", "Read only")
        val request = requireNotNull(rehearsalRequest(sample, "A single change with no tests"))
        val turn = request.messages.single()
        assertTrue(request.tools.isEmpty())
        assertEquals(Role.USER, turn.role)
        assertTrue("1. Read it\n2. Check CI" in turn.content)
        assertTrue(sample.askWhen in turn.content)
        assertTrue(sample.access in turn.content)
        assertTrue(sample.name !in request.systemPrompt.orEmpty())
        assertTrue(turn.content.endsWith("A single change with no tests"))
        assertNull(rehearsalRequest(sample, ""))
        assertNull(rehearsalRequest(sample.copy(access = ""), "Test"))
        assertNull(rehearsalRequest(sample, "token=" + "synthetic-example"))
        assertNull(rehearsalRequest(sample, "z".repeat(481)))
        assertEquals("next", requireNotNull(panelRequest("next")).messages.single().content)
    }
}

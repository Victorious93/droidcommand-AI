package ai.droidcommand.llm.pchost

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.routing.InferencePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceDispatchTest {
    private val address = (PcHostAddress.parse(PcHostKind.OLLAMA, "100.64.0.5") as PcHostAddressParse.Ok).address
    private val route = PcVoiceRoute(
        "settings-1", InferencePolicy.PC_ONLY,
        PcHostTarget(PcHostKind.OLLAMA, address, "test-model", PcModelLocation.SERVER_LOCAL, toolsForced = true),
        binding = PcVoicePrivateBinding("a".repeat(64), "fixture-path"), inspectedLocation = PcModelLocation.SERVER_LOCAL,
    )
    private fun dispatch() = assertNotNull(PcVoiceDispatch.fromSendTap(route, "  reviewed text  "))

    @Test fun `a reviewed request has one user message and no tools even if target forces tools in Chat`() {
        val d = dispatch()
        val request = assertNotNull(d.claim(true, route))
        assertEquals(listOf(Message(Role.USER, "reviewed text")), request.messages)
        assertTrue(request.tools.isEmpty())
        assertNull(request.systemPrompt)
        assertNull(request.responseFormat)
        assertEquals(512, request.maxOutputTokens)
        assertNull(d.claim(true, route))
        assertEquals("reply", d.finish(true, route, LlmResponse.Text(" reply ")))
        assertNull(d.finish(true, route, LlmResponse.Text("duplicate")))
    }

    @Test fun `unverified or changed routes and background sends fail closed`() {
        listOf(
            null,
            route.copy(binding = null),
            route.copy(inspectedLocation = PcModelLocation.UNKNOWN),
            route.copy(inspectedUpstream = "another-provider"),
            route.copy(target = route.target.copy(model = "replacement")),
            route.copy(settingsRevision = "settings-2"),
            route.copy(binding = route.binding?.copy(privatePathId = "replacement-path")),
        ).forEach { candidate ->
            val d = dispatch()
            assertNull(d.claim(true, candidate))
            assertNull(d.claim(true, route))
        }
        assertNull(dispatch().claim(false, route))
        assertNull(PcVoiceDispatch.fromSendTap(route.copy(inspectedLocation = PcModelLocation.CLOUD_BACKED), "hello"))
        assertNull(PcVoiceDispatch.fromSendTap(route, "/claude redirect"))
        assertNull(PcVoiceDispatch.fromSendTap(route, "a".repeat(4001)))
    }

    @Test fun `tools and replies after route changes cannot play`() {
        val d = dispatch()
        assertNotNull(d.claim(true, route))
        assertNull(d.finish(true, route, LlmResponse.ToolCall("unexpected", emptyMap())))
        assertNull(d.finish(true, route, LlmResponse.Text("late")))
        val e = dispatch()
        assertNotNull(e.claim(true, route))
        assertNull(e.finish(true, route.copy(settingsRevision = "changed"), LlmResponse.Text("late")))
    }

    @Test fun `ending one turn cannot cancel its replacement and fences synchronous callbacks`() {
        val old = dispatch()
        val newer = dispatch()
        assertNotNull(old.claim(true, route))
        assertNotNull(newer.claim(true, route))
        var aborted = false
        old.cancellation.attach {
            aborted = true
            assertNull(old.finish(true, route, LlmResponse.Text("late")))
        }
        old.end()
        assertTrue(aborted)
        assertTrue(old.cancellation.isCancelled)
        assertFalse(newer.cancellation.isCancelled)
        assertEquals("new", newer.finish(true, route, LlmResponse.Text("new")))
    }
}

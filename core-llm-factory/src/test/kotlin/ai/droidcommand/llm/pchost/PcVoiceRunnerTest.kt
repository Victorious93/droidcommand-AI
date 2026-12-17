package ai.droidcommand.llm.pchost

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation
import ai.droidcommand.remote.RequestCancelled
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PcVoiceRunnerTest {
    private val address = (PcHostAddress.parse(PcHostKind.OLLAMA, "100.64.0.5") as PcHostAddressParse.Ok).address
    private val route = PcVoiceRoute(
        "test-route", InferencePolicy.PC_ONLY,
        PcHostTarget(PcHostKind.OLLAMA, address, "test-model", PcModelLocation.SERVER_LOCAL, toolsForced = true),
        binding = PcVoicePrivateBinding("a".repeat(64), "fixture-path"), inspectedLocation = PcModelLocation.SERVER_LOCAL,
    )
    private var foreground = true
    private var requestCount = 0
    private var session: PcVoicePrivateSession? = null
    private val runner = PcVoiceRunner({ foreground }, { session })
    private fun dispatch() = assertNotNull(PcVoiceDispatch.fromSendTap(route, "reviewed"))

    private fun bind(
        evidence: PcVoiceRoute = route,
        reply: (LlmRequest, RequestCancellation) -> LlmResponse,
    ) {
        session = object : PcVoicePrivateSession {
            override val route = evidence
            override fun complete(request: LlmRequest, cancellation: RequestCancellation): LlmResponse {
                requestCount++
                return reply(request, cancellation)
            }
        }
    }

    @Test fun `exact binding gets reviewed text once with its own cancellation and no tools`() {
        val d = dispatch()
        bind { request, cancellation ->
            assertSame(d.cancellation, cancellation)
            assertEquals(listOf(Message(Role.USER, "reviewed")), request.messages)
            assertTrue(request.tools.isEmpty())
            LlmResponse.Text("voice reply")
        }
        assertEquals(PcVoiceRunResult.Text("voice reply"), runner.run(d))
        assertEquals(PcVoiceRunResult.Unavailable, runner.run(d))
        assertEquals(1, requestCount)
    }

    @Test fun `unavailable changed or background routes cannot invoke transport`() {
        val missing = dispatch()
        assertEquals(PcVoiceRunResult.Unavailable, runner.run(missing))
        bind { _, _ -> error("A missing connection must not be retried") }
        assertEquals(PcVoiceRunResult.Ended, runner.run(missing))
        bind(route.copy(settingsRevision = "replacement")) { _, _ -> error("Wrong session") }
        assertEquals(PcVoiceRunResult.Unavailable, runner.run(dispatch()))
        foreground = false
        assertEquals(PcVoiceRunResult.Ended, runner.run(dispatch()))
        assertEquals(0, requestCount)
    }

    @Test fun `route changes after launch discard replies instead of falling back`() {
        bind { _, _ ->
            bind(route.copy(inspectedLocation = PcModelLocation.CLOUD_BACKED)) { _, _ -> error("Fallback") }
            LlmResponse.Text("late")
        }
        assertEquals(PcVoiceRunResult.Unavailable, runner.run(dispatch()))
        assertEquals(1, requestCount)
    }

    @Test fun `stop aborts only the exact request and ignores a late transport reply`() {
        val d = dispatch()
        val other = dispatch()
        var aborted = false
        bind { _, cancellation ->
            cancellation.attach { aborted = true }
            d.end()
            LlmResponse.Text("late")
        }
        assertEquals(PcVoiceRunResult.Ended, runner.run(d))
        assertTrue(aborted)
        assertTrue(!other.cancellation.isCancelled)
        assertEquals(1, requestCount)
    }

    @Test fun `cancelled provider exits without retry and tool output is suppressed`() {
        bind { _, _ -> throw RequestCancelled() }
        assertEquals(PcVoiceRunResult.Ended, runner.run(dispatch()))
        bind { _, _ -> LlmResponse.ToolCall("unexpected", emptyMap()) }
        assertEquals(PcVoiceRunResult.Unavailable, runner.run(dispatch()))
        assertEquals(2, requestCount)
    }
}

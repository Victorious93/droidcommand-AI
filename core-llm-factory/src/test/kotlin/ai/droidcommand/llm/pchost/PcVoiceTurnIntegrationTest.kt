package ai.droidcommand.llm.pchost

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.routing.InferencePolicy
import ai.droidcommand.remote.RequestCancellation
import ai.droidcommand.voice.PcVoiceTurnGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceTurnIntegrationTest {
    private val address = (PcHostAddress.parse(PcHostKind.OLLAMA, "100.64.0.5") as PcHostAddressParse.Ok).address
    private val expected = PcVoiceRoute(
        "synthetic-settings-1",
        InferencePolicy.PC_ONLY,
        PcHostTarget(PcHostKind.OLLAMA, address, "fixture-model", PcModelLocation.SERVER_LOCAL),
        binding = PcVoicePrivateBinding("a".repeat(64), "fixture-path"),
        inspectedLocation = PcModelLocation.SERVER_LOCAL,
    )
    private class Fixture(private val initial: PcVoiceRoute) {
        val gate = PcVoiceTurnGate<PcVoiceRoute>()
        var foreground = true
        var route: PcVoiceRoute? = initial
        val drafts = mutableListOf<String>()
        val accepted = mutableListOf<String>()
        val requests = mutableListOf<LlmRequest>()
        val pending = mutableMapOf<PcVoiceTurnGate.Token, PcVoiceDispatch>()
        var reply: () -> LlmResponse = { LlmResponse.Text("fixture reply") }

        private fun verifiedRoute(): PcVoiceRoute? {
            val candidate = route ?: return null
            val observedBinding = candidate.binding ?: return null
            val expectedBinding = initial.binding ?: return null
            if (!foreground) return null
            return PcVoiceRouteProof.verify(
                PcVoiceSelection(candidate.settingsRevision, candidate.policy, candidate.target, expectedBinding),
                PcVoiceInspectedBinding(
                    candidate.target,
                    observedBinding,
                    PcModelFacts(location = candidate.inspectedLocation, upstream = candidate.inspectedUpstream),
                    1_000L,
                ),
                1_001L,
            )
        }

        private val runner = PcVoiceRunner({ foreground }) {
            verifiedRoute()?.let { proof ->
                object : PcVoicePrivateSession {
                    override val route = proof

                    override fun complete(request: LlmRequest, cancellation: RequestCancellation): LlmResponse {
                        cancellation.throwIfCancelled()
                        requests.add(request)
                        return reply()
                    }
                }
            }
        }

        fun begin(): PcVoiceTurnGate.Token? = gate.begin(foreground, microphonePermitted = true, verifiedPc = verifiedRoute())

        fun draft(token: PcVoiceTurnGate.Token): Boolean = gate.transcript(token, " dictated only ", drafts::add)

        fun send(token: PcVoiceTurnGate.Token, text: String): Boolean =
            gate.submit(token, text, verifiedRoute()) { pin, reviewed ->
                // A UI worker is only queued here. Don't run the transport under the gate lock.
                pending[token] = assertNotNull(PcVoiceDispatch.fromSendTap(pin, reviewed))
            }

        fun work(token: PcVoiceTurnGate.Token): PcVoiceRunResult = runner.run(assertNotNull(pending[token]))

        fun deliver(token: PcVoiceTurnGate.Token, actual: PcVoiceRoute, result: PcVoiceRunResult): Boolean =
            result is PcVoiceRunResult.Text && gate.reply(token, actual, verifiedRoute(), result.value, accepted::add)

        fun end() = gate.end { token -> pending.remove(token)?.end() }
    }

    @Test
    fun `dictation and duplicate taps cannot send extra requests`() {
        val ui = Fixture(expected)
        val token = assertNotNull(ui.begin())
        assertFalse(ui.send(token, "unreviewed"))
        assertTrue(ui.draft(token))
        assertEquals(listOf("dictated only"), ui.drafts)
        assertTrue(ui.requests.isEmpty())
        assertTrue(ui.pending.isEmpty())
        assertTrue(ui.send(token, "reviewed edit"))
        assertFalse(ui.send(token, "duplicate"))
        val result = ui.work(token)
        assertTrue(ui.deliver(token, expected, result))
        assertFalse(ui.deliver(token, expected, result))
        val request = ui.requests.single()
        assertEquals(listOf(Message(Role.USER, "reviewed edit")), request.messages)
        assertTrue(request.tools.isEmpty())
        assertEquals(listOf("fixture reply"), ui.accepted)
    }

    @Test
    fun `untrusted proof and a changed queued target never connect`() {
        val ui = Fixture(expected)
        ui.route = expected.copy(binding = null)
        assertNull(ui.begin())
        ui.route = expected
        val token = assertNotNull(ui.begin())
        assertTrue(ui.draft(token))
        assertTrue(ui.send(token, "reviewed"))
        ui.route = expected.copy(settingsRevision = "other-settings")
        assertEquals(PcVoiceRunResult.Unavailable, ui.work(token))
        assertTrue(ui.requests.isEmpty())
    }

    @Test
    fun `End and a new turn reject a previously completed worker result`() {
        val ui = Fixture(expected)
        val first = assertNotNull(ui.begin())
        assertTrue(ui.draft(first))
        assertTrue(ui.send(first, "first"))
        val previous = assertIs<PcVoiceRunResult.Text>(ui.work(first))
        ui.end()
        val second = assertNotNull(ui.begin())
        assertTrue(ui.draft(second))
        assertTrue(ui.send(second, "second"))
        assertFalse(ui.deliver(first, expected, previous))
        assertTrue(ui.deliver(second, expected, ui.work(second)))
        assertEquals(2, ui.requests.size)
        assertEquals(listOf("fixture reply"), ui.accepted)
    }

    @Test
    fun `leaving foreground during a request suppresses the reply`() {
        val ui = Fixture(expected)
        val token = assertNotNull(ui.begin())
        assertTrue(ui.draft(token))
        assertTrue(ui.send(token, "reviewed"))
        ui.reply = {
            ui.foreground = false
            ui.end()
            LlmResponse.Text("must not reach UI")
        }
        assertEquals(PcVoiceRunResult.Ended, ui.work(token))
        assertEquals(1, ui.requests.size)
        assertTrue(ui.accepted.isEmpty())
    }
}

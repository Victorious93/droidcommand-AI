package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PcVoiceRouteProofTest {
    private val address = (PcHostAddress.parse(PcHostKind.OLLAMA, "100.64.0.5") as PcHostAddressParse.Ok).address
    private val target = PcHostTarget(PcHostKind.OLLAMA, address, "test-model", PcModelLocation.SERVER_LOCAL)
    private val binding = PcVoicePrivateBinding("a".repeat(64), "fixture-path")
    private val selected = PcVoiceSelection("revision-1", InferencePolicy.PC_ONLY, target, binding)
    private val observed = PcVoiceInspectedBinding(target, binding, PcModelFacts(location = PcModelLocation.SERVER_LOCAL), 1_000L)

    @Test
    fun `fresh matching private inspection proves only the chosen target`() {
        val route = assertNotNull(PcVoiceRouteProof.verify(selected, observed, 1_001L))
        assertEquals(target, route.target)
        assertEquals(binding, route.binding)
        assertEquals(route, PcVoiceRouteProof.verify(selected, observed.copy(observedMonotonicMillis = 1_002L), 1_003L))
    }

    @Test
    fun `missing inspection or another peer path or model cannot prove the route`() {
        assertNull(PcVoiceRouteProof.verify(selected, null, 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(target = target.copy(model = "other")), 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(measuredBinding = binding.copy(privatePathId = "other")), 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(measuredBinding = binding.copy(peerSpkiSha256 = "b".repeat(64))), 1_000L))
    }

    @Test
    fun `stale future failed and non-local inspections are rejected`() {
        assertNull(PcVoiceRouteProof.verify(selected, observed, 31_001L))
        assertNull(PcVoiceRouteProof.verify(selected, observed, 999L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(facts = observed.facts.copy(problem = "unavailable")), 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(facts = observed.facts.copy(location = PcModelLocation.CLOUD_BACKED)), 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected, observed.copy(facts = observed.facts.copy(upstream = "another-provider")), 1_000L))
        assertNull(PcVoiceRouteProof.verify(selected.copy(policy = InferencePolicy.PC_THEN_DEVICE), observed, 1_000L))
    }
}

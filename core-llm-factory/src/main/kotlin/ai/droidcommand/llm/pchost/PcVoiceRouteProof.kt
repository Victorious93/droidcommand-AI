package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy

/** Non-secret identity of an authenticated PC on one bound private network path. */
internal data class PcVoicePrivateBinding(val peerSpkiSha256: String, val privatePathId: String) {
    val isWellFormed: Boolean get() = privatePathId.isNotBlank() && sha256.matches(peerSpkiSha256)

    private companion object {
        val sha256 = Regex("[0-9a-f]{64}")
    }
}

/** Values deliberately selected by the owner, never learned from the inspection response. */
internal data class PcVoiceSelection(
    val settingsRevision: String,
    val policy: InferencePolicy,
    val target: PcHostTarget,
    val expectedBinding: PcVoicePrivateBinding,
)

/**
 * Supplied only after a future connector authenticates the peer key and verifies the private path.
 * The model facts must come from inspection on that same connection. Not a configuration flag or
 * a proof that can be inferred from a numeric IP address or a server's unauthenticated response.
 */
internal data class PcVoiceInspectedBinding(
    val target: PcHostTarget,
    val measuredBinding: PcVoicePrivateBinding,
    val facts: PcModelFacts,
    val observedMonotonicMillis: Long,
)

internal object PcVoiceRouteProof {
    private const val MAX_AGE_MILLIS = 30_000L

    fun verify(
        selected: PcVoiceSelection,
        observed: PcVoiceInspectedBinding?,
        nowMonotonicMillis: Long,
    ): PcVoiceRoute? {
        if (observed == null || selected.target != observed.target) return null
        val expected = selected.expectedBinding
        if (!expected.isWellFormed) return null
        if (observed.measuredBinding != expected || !observed.facts.reachable) return null
        if (observed.observedMonotonicMillis < 0 || nowMonotonicMillis < observed.observedMonotonicMillis) return null
        if (nowMonotonicMillis - observed.observedMonotonicMillis > MAX_AGE_MILLIS) return null
        return PcVoiceRoute(
            settingsRevision = selected.settingsRevision,
            policy = selected.policy,
            target = selected.target,
            binding = expected,
            inspectedLocation = observed.facts.location,
            inspectedUpstream = observed.facts.upstream,
        ).takeIf { it.eligible }
    }
}

package ai.droidcommand.llm.pchost

import ai.droidcommand.llm.routing.InferencePolicy

/** Narrow port for an already authenticated, network-bound HTTPS channel. */
internal interface PcVoiceInspectionChannel : AutoCloseable {
    /**
     * This is measured by the transport, not copied from settings. Null means unverified or
     * disconnected. The same network and key must be enforced by the transport on every request.
     */
    fun verifiedBinding(): PcVoicePrivateBinding?

    /** Inspect only the selected model. No redirect, fallback, chat request or retry. */
    fun inspectModel(target: PcHostTarget, bearer: String): PcVoiceInspectedBinding?
}

/**
 * A credential-free preflight must authenticate the intended TLS key on the approved private
 * network before handing an endpoint channel to this guard. The platform channel is not wired
 * yet; in particular ordinary unbound PC Chat transports must not be used to implement this port.
 */
internal class PcVoiceInspectionGuard(
    private val currentSelection: () -> PcVoiceSelection?,
    private val openWithoutCredentials: (PcVoiceSelection) -> PcVoiceInspectionChannel?,
    private val readBearerFor: (PcVoiceSelection) -> String?,
    private val monotonicMillis: () -> Long,
) {
    fun inspect(): PcVoiceRoute? {
        val selected = currentSelection() ?: return null
        if (!selected.target.address.https || selected.policy != InferencePolicy.PC_ONLY ||
            !selected.expectedBinding.isWellFormed || selected.settingsRevision.isBlank() ||
            selected.target.model.isBlank() || selected.target.location != PcModelLocation.SERVER_LOCAL ||
            selected.target.upstream != null
        ) {
            return null
        }
        val channel = openWithoutCredentials(selected) ?: return null
        return channel.use {
            if (channel.verifiedBinding() != selected.expectedBinding || currentSelection() != selected) return null
            val bearer = readBearerFor(selected)?.takeIf { it.isNotBlank() } ?: return null
            if (channel.verifiedBinding() != selected.expectedBinding || currentSelection() != selected) return null
            val observed = channel.inspectModel(selected.target, bearer) ?: return null
            if (channel.verifiedBinding() != selected.expectedBinding || currentSelection() != selected) return null
            PcVoiceRouteProof.verify(selected, observed, monotonicMillis())
        }
    }
}

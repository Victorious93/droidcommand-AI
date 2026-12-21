package ai.droidcommand.llm.pchost

import java.net.URI

/**
 * Talk to PC connection check: fail-closed HTTPS + owner pin + TLS identity, then the existing
 * metadata probe ([PcHostDiagnostics]). Never falls back to plain HTTP or an unverified
 * certificate. Never sends a chat, audio, or inference request. Listing a model is not running it.
 *
 * When [talkToPcEnabled] is false this returns the unknown placeholder and does not open a socket.
 */
class TalkToPcSecureCheck(
    private val client: PcHostClient,
    private val peer: TalkToPcPeerVerifier,
    private val listMetadata: (PcHostKind, PcHostAddress, String, String?) -> PcHostCheckReport = { kind, address, model, key ->
        PcHostDiagnostics.check(kind, address, model, key, client)
    },
) {
    fun check(
        talkToPcEnabled: Boolean,
        kind: PcHostKind,
        address: PcHostAddress,
        chosenModel: String,
        key: String?,
        expectedSpkiSha256: String?,
    ): PcHostCheckReport {
        val host = address.base
        val model = chosenModel.trim()
        if (!talkToPcEnabled) return PcHostCheckReport.unknown(host, model)

        val pin = expectedSpkiSha256?.let(TalkToPcPin::normalize)
        if (pin == null) {
            return gated(
                host,
                model,
                reachability = PcCheckFact(
                    PcCheckState.UNKNOWN,
                    "This PC: not checked yet (approve a certificate pin first)",
                ),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: no approved PC public-key pin. Talk to PC will not connect.",
                ),
            )
        }
        if (!address.https) {
            return gated(
                host,
                model,
                reachability = PcCheckFact(
                    PcCheckState.FAILED,
                    "This PC: Talk to PC needs https://. Plain HTTP was refused.",
                ),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: not checked. Plain HTTP is not trusted.",
                ),
            )
        }

        val uri = runCatching { URI(address.base) }.getOrNull()
        if (uri == null) {
            return gated(
                host,
                model,
                reachability = PcCheckFact(PcCheckState.FAILED, "This PC: cannot be reached"),
                certificate = PcCheckFact.UNKNOWN_CERTIFICATE,
            )
        }

        val tls = peer.assess(uri, pin)
        return when (tls) {
            TalkToPcTlsOutcome.TRUSTED -> {
                val listed = listMetadata(kind, address, model, key)
                listed.copy(
                    certificate = PcCheckFact(
                        PcCheckState.OK,
                        "Certificate: this PC's key matches the approved pin",
                    ),
                    execution = PcCheckFact.NOT_EXECUTED,
                )
            }
            TalkToPcTlsOutcome.REFUSED_CLEARTEXT -> gated(
                host,
                model,
                reachability = PcCheckFact(
                    PcCheckState.FAILED,
                    "This PC: Talk to PC needs https://. Plain HTTP was refused.",
                ),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: not checked. Plain HTTP is not trusted.",
                ),
            )
            TalkToPcTlsOutcome.SELECTION_LOST -> gated(
                host,
                model,
                reachability = PcCheckFact(
                    PcCheckState.FAILED,
                    "This PC: the private connection is no longer selected",
                ),
                certificate = PcCheckFact.UNKNOWN_CERTIFICATE,
            )
            TalkToPcTlsOutcome.UNREACHABLE -> gated(
                host,
                model,
                reachability = PcCheckFact(PcCheckState.FAILED, "This PC: cannot be reached"),
                certificate = PcCheckFact.UNKNOWN_CERTIFICATE,
            )
            TalkToPcTlsOutcome.PIN_MISMATCH -> gated(
                host,
                model,
                reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: this PC's key does not match the approved pin",
                ),
            )
            TalkToPcTlsOutcome.UNTRUSTED_CERTIFICATE -> gated(
                host,
                model,
                reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: this PC's certificate is not trusted",
                ),
            )
            TalkToPcTlsOutcome.INVALID_PIN -> gated(
                host,
                model,
                reachability = PcCheckFact(
                    PcCheckState.UNKNOWN,
                    "This PC: not checked yet (approve a certificate pin first)",
                ),
                certificate = PcCheckFact(
                    PcCheckState.FAILED,
                    "Certificate: that pin is not a SHA-256 public-key fingerprint",
                ),
            )
        }
    }

    private fun gated(
        host: String,
        model: String,
        reachability: PcCheckFact,
        certificate: PcCheckFact,
    ): PcHostCheckReport = PcHostCheckReport(
        host = host,
        chosenModel = model,
        reachability = reachability,
        authorization = PcCheckFact.UNKNOWN_AUTHORIZATION,
        model = if (model.isBlank()) PcCheckFact.UNKNOWN_MODEL else PcCheckFact(PcCheckState.UNKNOWN, "Model: not checked yet"),
        certificate = certificate,
        execution = PcCheckFact.NOT_EXECUTED,
    )
}

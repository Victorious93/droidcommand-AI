package ai.droidcommand.llm.pchost

/**
 * One axis of a Talk to PC check: private-host reachability, current authorization, or chosen
 * model availability. Unchecked is [UNKNOWN] — never guessed from a missing result.
 */
enum class PcCheckState {
    /** Not checked yet, or the last result was cleared. */
    UNKNOWN,

    /** This axis was checked and succeeded. */
    OK,

    /** This axis was checked and failed. */
    FAILED,
}

/** One sentence for a single axis, plus the machine state screens and tests branch on. */
data class PcCheckFact(
    val state: PcCheckState,
    val message: String,
) {
    companion object {
        val UNKNOWN_REACHABILITY = PcCheckFact(PcCheckState.UNKNOWN, "This PC: not checked yet")
        val UNKNOWN_AUTHORIZATION = PcCheckFact(PcCheckState.UNKNOWN, "Access: not checked yet")
        val UNKNOWN_MODEL = PcCheckFact(PcCheckState.UNKNOWN, "Model: not checked yet")
    }
}

/**
 * The three Talk to PC facts after **Save and test connection**, or the unknown placeholder
 * before a check. Never a chat, audio, or inference request; never a cloud fallback.
 */
data class PcHostCheckReport(
    val host: String,
    val chosenModel: String,
    val reachability: PcCheckFact,
    val authorization: PcCheckFact,
    val model: PcCheckFact,
    val listed: List<PcHostModel> = emptyList(),
    /** Paths this check asked the private host. Tests use this to prove no chat or audio ran. */
    val requestedPaths: List<String> = emptyList(),
) {
    val allUnknown: Boolean
        get() = reachability.state == PcCheckState.UNKNOWN &&
            authorization.state == PcCheckState.UNKNOWN &&
            model.state == PcCheckState.UNKNOWN

    /** Re-evaluate only the model axis from a list already fetched. No new request. */
    fun withChosenModel(modelName: String): PcHostCheckReport {
        val trimmed = modelName.trim()
        if (reachability.state != PcCheckState.OK || authorization.state != PcCheckState.OK) {
            return copy(chosenModel = trimmed, model = PcCheckFact.UNKNOWN_MODEL)
        }
        return copy(chosenModel = trimmed, model = PcHostDiagnostics.modelFact(trimmed, listed))
    }

    companion object {
        fun unknown(host: String = "", chosenModel: String = ""): PcHostCheckReport =
            PcHostCheckReport(
                host = host,
                chosenModel = chosenModel,
                reachability = PcCheckFact.UNKNOWN_REACHABILITY,
                authorization = PcCheckFact.UNKNOWN_AUTHORIZATION,
                model = PcCheckFact.UNKNOWN_MODEL,
            )
    }
}

/**
 * Interprets a [PcHostClient.probe] (model list + version) as three separate facts. The probe
 * already talks only to the typed private host; this never retries elsewhere, never posts a
 * chat or audio body, and never treats a cloud-backed listing as the chosen model being on the PC.
 */
object PcHostDiagnostics {
    private val INFERENCE_PATHS = listOf(
        "/v1/chat/completions",
        "/api/chat",
        "/api/generate",
        "/v1/audio",
        "/audio/",
        "/api/embeddings",
        "/v1/embeddings",
    )

    fun isMetadataPath(path: String): Boolean {
        val clean = path.substringBefore('?')
        return INFERENCE_PATHS.none { marker -> clean.contains(marker) }
    }

    /**
     * Asks [client] for the model list on [address] and splits the answer into three facts.
     * One private-host probe. Nothing is generated.
     */
    fun check(
        kind: PcHostKind,
        address: PcHostAddress,
        chosenModel: String,
        key: String?,
        client: PcHostClient,
    ): PcHostCheckReport {
        val probe = client.probe(kind, address, key)
        return fromProbe(address.base, chosenModel, probe)
    }

    fun fromProbe(
        host: String,
        chosenModel: String,
        probe: PcHostProbe,
        requestedPaths: List<String> = emptyList(),
    ): PcHostCheckReport {
        val trimmedHost = host.trim()
        val trimmedModel = chosenModel.trim()
        return when (probe) {
            is PcHostProbe.Failed -> failed(trimmedHost, trimmedModel, probe, requestedPaths)
            is PcHostProbe.Reachable -> PcHostCheckReport(
                host = trimmedHost,
                chosenModel = trimmedModel,
                reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                authorization = PcCheckFact(PcCheckState.OK, "Access: model listing allowed"),
                model = modelFact(trimmedModel, probe.models),
                listed = probe.models,
                requestedPaths = requestedPaths,
            )
        }
    }

    internal fun modelFact(chosenModel: String, listed: List<PcHostModel>): PcCheckFact {
        if (chosenModel.isBlank()) {
            return PcCheckFact(PcCheckState.UNKNOWN, "Model: not checked yet (pick a model first)")
        }
        val found = listed.firstOrNull { it.id == chosenModel }
        return when {
            found == null ->
                PcCheckFact(PcCheckState.FAILED, "Model: \"$chosenModel\" is not listed by this server")
            found.location == PcModelLocation.CLOUD_BACKED ->
                PcCheckFact(
                    PcCheckState.FAILED,
                    "Model: \"$chosenModel\" is forwarded to the internet, not run on this PC",
                )
            found.location == PcModelLocation.SERVER_LOCAL ->
                PcCheckFact(PcCheckState.OK, "Model: \"$chosenModel\" is reported on this PC (not run)")
            else ->
                PcCheckFact(PcCheckState.UNKNOWN, "Model: \"$chosenModel\" is listed; execution location unknown")
        }
    }

    private fun failed(
        host: String,
        chosenModel: String,
        probe: PcHostProbe.Failed,
        requestedPaths: List<String>,
    ): PcHostCheckReport {
        val unknownModel = if (chosenModel.isBlank()) {
            PcCheckFact.UNKNOWN_MODEL
        } else {
            PcCheckFact(PcCheckState.UNKNOWN, "Model: not checked yet")
        }
        return when (probe.problem) {
            PcHostProblem.AUTHENTICATION -> PcHostCheckReport(
                host = host,
                chosenModel = chosenModel,
                reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                authorization = PcCheckFact(PcCheckState.FAILED, "Access: refused"),
                model = unknownModel,
                requestedPaths = requestedPaths,
            )
            PcHostProblem.UNREACHABLE, PcHostProblem.TIMEOUT, PcHostProblem.DISCONNECTED,
            PcHostProblem.CLEARTEXT_REFUSED,
            -> PcHostCheckReport(
                host = host,
                chosenModel = chosenModel,
                reachability = PcCheckFact(PcCheckState.FAILED, "This PC: cannot be reached"),
                authorization = PcCheckFact.UNKNOWN_AUTHORIZATION,
                model = unknownModel,
                requestedPaths = requestedPaths,
            )
            PcHostProblem.NOT_COMPATIBLE, PcHostProblem.SERVER_ERROR, PcHostProblem.MODEL_MISSING ->
                PcHostCheckReport(
                    host = host,
                    chosenModel = chosenModel,
                    reachability = PcCheckFact(PcCheckState.OK, "This PC: reachable on your private network"),
                    authorization = PcCheckFact(PcCheckState.UNKNOWN, "Access: not confirmed by this reply"),
                    model = unknownModel,
                    requestedPaths = requestedPaths,
                )
        }
    }
}

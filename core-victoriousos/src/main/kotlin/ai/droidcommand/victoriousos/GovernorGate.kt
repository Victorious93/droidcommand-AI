package ai.droidcommand.victoriousos

import java.security.SecureRandom

sealed interface AdmissionOutcome {
    /** Load at [contextTokens] (may be smaller than requested). Evict these resident model ids first. */
    data class Admitted(val contextTokens: Int, val requestedContext: Int, val evict: List<String>, val contextReduced: Boolean) : AdmissionOutcome
    data class Rejected(val code: String, val reason: String) : AdmissionOutcome

    /**
     * The privileged service is not there, the contract major does not match, or the bind failed.
     * LocalLlmProvider must keep using its existing RamFit path — DroidCommand-AI works on stock Android.
     */
    data class ServiceUnavailable(val reason: String) : AdmissionOutcome
}

sealed interface FailurePlan {
    data class RetryWithContext(val contextTokens: Int) : FailurePlan
    data class GiveUp(val reason: String) : FailurePlan
    data class ServiceUnavailable(val reason: String) : FailurePlan
}

/**
 * The only API LocalLlmProvider should call. Handles nonces, JSON, and the "service missing" fallback.
 * It never loads a model: DroidCommand-AI's InferenceBackend does that, then reports back.
 */
class GovernorGate(
    private val client: VictoriousOsClient,
    private val initiator: Initiator = Initiator.OWNER_UI,
    private val clock: () -> Long = System::currentTimeMillis,
    private val nonce: () -> String = { randomNonce() },
) {
    val available: Boolean
        get() = client.available && runCatching { Contract.compatible(client.contractVersion()) }.getOrDefault(false)

    fun requestLoad(model: ModelDescription, settings: LoadSettings, priority: WorkloadPriority): AdmissionOutcome {
        if (!available) return AdmissionOutcome.ServiceUnavailable("VictoriousOS system service is not present; using local RamFit")
        val raw = try {
            client.requestModelLoad(initiator.wire, nonce(), clock(), model.toJson(), settings.toJson(), priority.wire)
        } catch (e: Exception) {
            return AdmissionOutcome.ServiceUnavailable(e.message ?: "governor call failed")
        }
        val m = try {
            JsonLite.obj(raw)
        } catch (e: ContractException) {
            return AdmissionOutcome.Rejected("bad_request", e.message ?: "unreadable admission response")
        }
        return when (JsonLite.strOrNull(m, "decision")) {
            "admitted" -> AdmissionOutcome.Admitted(
                contextTokens = JsonLite.intOrNull(m, "context_tokens") ?: settings.contextTokens,
                requestedContext = JsonLite.intOrNull(m, "requested_context_tokens") ?: settings.contextTokens,
                evict = JsonLite.listOrNull(m, "evict")?.mapNotNull { it as? String } ?: emptyList(),
                contextReduced = JsonLite.boolOrNull(m, "context_reduced") ?: false,
            )
            "rejected" -> AdmissionOutcome.Rejected(JsonLite.strOrNull(m, "code") ?: "rejected", JsonLite.strOrNull(m, "reason") ?: "rejected")
            "denied" -> when (JsonLite.strOrNull(m, "code")) {
                "unavailable" -> AdmissionOutcome.ServiceUnavailable(JsonLite.strOrNull(m, "reason") ?: "denied")
                "unauthenticated" -> AdmissionOutcome.Rejected("unauthenticated", JsonLite.strOrNull(m, "reason") ?: "caller not trusted")
                else -> AdmissionOutcome.Rejected(JsonLite.strOrNull(m, "code") ?: "denied", JsonLite.strOrNull(m, "reason") ?: "denied")
            }
            else -> AdmissionOutcome.Rejected("bad_request", "unexpected admission decision")
        }
    }

    fun onLoaded(modelId: String, peakBytes: Long, residentBytes: Long, loadMs: Long, tokensPerSecond: Double = 0.0) {
        if (!available) return
        runCatching { client.reportLoaded(nonce(), clock(), modelId, peakBytes, residentBytes, loadMs, tokensPerSecond) }
    }

    fun onLoadFailed(modelId: String, outcome: String, detail: String): FailurePlan {
        if (!available) return FailurePlan.ServiceUnavailable("VictoriousOS system service is not present")
        val raw = try {
            client.reportLoadFailed(nonce(), clock(), modelId, outcome, detail)
        } catch (e: Exception) {
            return FailurePlan.ServiceUnavailable(e.message ?: "report failed")
        }
        val m = try {
            JsonLite.obj(raw)
        } catch (_: ContractException) {
            return FailurePlan.GiveUp("unreadable failure plan")
        }
        return when (JsonLite.strOrNull(m, "decision")) {
            "retry" -> FailurePlan.RetryWithContext(JsonLite.intOrNull(m, "context_tokens") ?: 0)
            "give_up" -> FailurePlan.GiveUp(JsonLite.strOrNull(m, "reason") ?: "give up")
            "denied" -> FailurePlan.ServiceUnavailable(JsonLite.strOrNull(m, "reason") ?: "denied")
            else -> FailurePlan.GiveUp("unexpected failure decision")
        }
    }

    fun onUnloaded(modelId: String) {
        if (!available) return
        runCatching { client.reportUnloaded(nonce(), clock(), modelId) }
    }

    fun setMemoryProfile(profile: String, persistAcrossReboot: Boolean = false, fleetDeviceId: String? = null): Map<String, Any?> {
        if (!available) return mapOf("decision" to "denied", "code" to "unavailable", "reason" to "VictoriousOS system service is not present")
        return JsonLite.obj(client.setMemoryProfile(initiator.wire, nonce(), clock(), profile, persistAcrossReboot, fleetDeviceId))
    }

    fun resources(): Map<String, Any?>? {
        if (!available) return null
        val m = JsonLite.obj(client.resources(nonce(), clock()))
        return if (JsonLite.strOrNull(m, "decision") == "denied") null else m
    }

    companion object {
        private val rng = SecureRandom()
        fun randomNonce(): String {
            val b = ByteArray(16)
            rng.nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}

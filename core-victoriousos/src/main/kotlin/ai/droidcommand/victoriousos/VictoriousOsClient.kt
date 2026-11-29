package ai.droidcommand.victoriousos

/**
 * Transport to IVictoriousSystem. The Android Binder implementation is in ../android;
 * LocalLlmProvider and FleetWorker depend only on this, so they stay testable on a JVM
 * and keep working when the service is missing (stock Android / non-VictoriousOS ROM).
 */
interface VictoriousOsClient {
    /** False when the privileged service is not installed, not bound, or the contract major mismatches. */
    val available: Boolean

    fun contractVersion(): Int
    fun capabilityReport(): String
    fun resources(nonce: String, sentAtMs: Long): String
    fun requestModelLoad(initiator: String, nonce: String, sentAtMs: Long, modelJson: String, configJson: String, priority: String): String
    fun reportLoaded(nonce: String, sentAtMs: Long, modelId: String, peakBytes: Long, residentBytes: Long, loadMs: Long, tokensPerSecond: Double): String
    fun reportLoadFailed(nonce: String, sentAtMs: Long, modelId: String, outcome: String, detail: String): String
    fun reportUnloaded(nonce: String, sentAtMs: Long, modelId: String): String
    fun setMemoryProfile(initiator: String, nonce: String, sentAtMs: Long, profile: String, persistAcrossReboot: Boolean, fleetDeviceId: String?): String
}

/** Used on every phone that is not running VictoriousOS, and whenever bind fails. */
object UnavailableClient : VictoriousOsClient {
    override val available: Boolean = false
    override fun contractVersion() = 0
    override fun capabilityReport() = denied()
    override fun resources(nonce: String, sentAtMs: Long) = denied()
    override fun requestModelLoad(initiator: String, nonce: String, sentAtMs: Long, modelJson: String, configJson: String, priority: String) = denied()
    override fun reportLoaded(nonce: String, sentAtMs: Long, modelId: String, peakBytes: Long, residentBytes: Long, loadMs: Long, tokensPerSecond: Double) = denied()
    override fun reportLoadFailed(nonce: String, sentAtMs: Long, modelId: String, outcome: String, detail: String) = denied()
    override fun reportUnloaded(nonce: String, sentAtMs: Long, modelId: String) = denied()
    override fun setMemoryProfile(initiator: String, nonce: String, sentAtMs: Long, profile: String, persistAcrossReboot: Boolean, fleetDeviceId: String?) = denied()

    private fun denied() = JsonLite.write(mapOf("decision" to "denied", "code" to "unavailable", "reason" to "VictoriousOS system service is not present"))
}

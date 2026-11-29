package ai.droidcommand.victoriousos

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** In-memory IVictoriousSystem stand-in: records calls and returns scripted JSON. */
class FakeClient(
    override var available: Boolean = true,
    var version: Int = Contract.pack(),
) : VictoriousOsClient {
    val calls = ArrayList<String>()
    var loadResponse = """{"decision":"admitted","context_tokens":2048,"requested_context_tokens":4096,"context_reduced":true,"evict":["old-model"]}"""
    var failResponse = """{"decision":"retry","context_tokens":1024}"""
    var throwOnLoad = false

    override fun contractVersion() = version
    override fun capabilityReport() = "{}"
    override fun resources(nonce: String, sentAtMs: Long): String {
        calls += "resources"
        return """{"schema":1,"profile":"balanced","ram_total_bytes":8589934592,"ram_available_bytes":5368709120,"ai_budget_bytes":3000000000,"thermal":"none","backends":["cpu"],"models":[],"inference_ready":true}"""
    }
    override fun requestModelLoad(initiator: String, nonce: String, sentAtMs: Long, modelJson: String, configJson: String, priority: String): String {
        calls += "load:$initiator:$priority:$nonce:$modelJson"
        if (throwOnLoad) throw IllegalStateException("binder died")
        return loadResponse
    }
    override fun reportLoaded(nonce: String, sentAtMs: Long, modelId: String, peakBytes: Long, residentBytes: Long, loadMs: Long, tokensPerSecond: Double): String {
        calls += "loaded:$modelId:$peakBytes"
        return """{"decision":"recorded"}"""
    }
    override fun reportLoadFailed(nonce: String, sentAtMs: Long, modelId: String, outcome: String, detail: String): String {
        calls += "failed:$modelId:$outcome"
        return failResponse
    }
    override fun reportUnloaded(nonce: String, sentAtMs: Long, modelId: String): String {
        calls += "unloaded:$modelId"
        return """{"decision":"recorded"}"""
    }
    override fun setMemoryProfile(initiator: String, nonce: String, sentAtMs: Long, profile: String, persistAcrossReboot: Boolean, fleetDeviceId: String?): String {
        calls += "profile:$profile"
        return """{"decision":"applied","profile":"$profile"}"""
    }
}

class GovernorGateTest {
    private val model = ModelDescription("llama-3.2-3b-q4km", fileBytes = 2_019_377_440, quantization = "Q4_K_M", blockCount = 28, embeddingLength = 3072, headCount = 24, headCountKv = 8)
    private val cfg = LoadSettings(4096)
    private var n = 0
    private fun gate(c: FakeClient) = GovernorGate(c, Initiator.OWNER_UI, clock = { 1_000L }, nonce = { "nonce-%04d".format(++n) })

    @Test fun admitsAndMayReduceContext() {
        val c = FakeClient()
        val d = gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE)
        val a = assertIs<AdmissionOutcome.Admitted>(d)
        assertEquals(2048, a.contextTokens)
        assertTrue(a.contextReduced)
        assertEquals(listOf("old-model"), a.evict)
        assertTrue(c.calls.single().startsWith("load:owner_ui:interactive:"))
        assertTrue(c.calls.single().contains("\"id\":\"llama-3.2-3b-q4km\""))
    }

    @Test fun rejectionIsSurfaced() {
        val c = FakeClient().apply { loadResponse = """{"decision":"rejected","code":"too_large_for_device","reason":"use a smaller quant"}""" }
        val d = gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE)
        val r = assertIs<AdmissionOutcome.Rejected>(d)
        assertEquals("too_large_for_device", r.code)
        assertEquals("use a smaller quant", r.reason)
    }

    @Test fun missingServiceFallsBackToRamFit() {
        val c = FakeClient(available = false)
        val d = gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE)
        assertIs<AdmissionOutcome.ServiceUnavailable>(d)
        assertTrue(c.calls.isEmpty(), "must not call a missing service")
        gate(c).onLoaded("x", 1, 1, 1)
        assertTrue(c.calls.isEmpty())
    }

    @Test fun wrongContractMajorIsUnavailable() {
        val c = FakeClient(version = Contract.pack(2, 0))
        assertIs<AdmissionOutcome.ServiceUnavailable>(gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE))
    }

    @Test fun grantDeniedWithoutServiceIsUnavailableSoStockPathRuns() {
        val c = FakeClient().apply { loadResponse = """{"decision":"denied","code":"unavailable","reason":"not installed"}""" }
        assertIs<AdmissionOutcome.ServiceUnavailable>(gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE))
    }

    @Test fun noGrantIsARejectionNotAFallback() {
        val c = FakeClient().apply { loadResponse = """{"decision":"denied","code":"no_grant","reason":"owner has not granted model.manage"}""" }
        val r = assertIs<AdmissionOutcome.Rejected>(gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE))
        assertEquals("no_grant", r.code)
    }

    @Test fun binderCrashFallsBack() {
        val c = FakeClient().apply { throwOnLoad = true }
        assertIs<AdmissionOutcome.ServiceUnavailable>(gate(c).requestLoad(model, cfg, WorkloadPriority.INTERACTIVE))
    }

    @Test fun loadFailureOffersRetryThenGiveUp() {
        val c = FakeClient()
        val g = gate(c)
        assertEquals(FailurePlan.RetryWithContext(1024), g.onLoadFailed("m", "oom_killed", "lmkd"))
        c.failResponse = """{"decision":"give_up","reason":"still too big"}"""
        val give = assertIs<FailurePlan.GiveUp>(g.onLoadFailed("m", "oom_killed", "again"))
        assertEquals("still too big", give.reason)
    }

    @Test fun reportsAreNoopsWithoutService() {
        val c = FakeClient(available = false)
        val g = gate(c)
        assertIs<FailurePlan.ServiceUnavailable>(g.onLoadFailed("m", "oom_killed", "x"))
        g.onUnloaded("m")
        assertTrue(c.calls.isEmpty())
    }

    @Test fun newerMinorIsCompatible() {
        assertTrue(Contract.compatible(Contract.pack(1, 9)))
        assertFalse(Contract.compatible(Contract.pack(2, 0)))
        assertEquals(0x10000, Contract.pack())
    }

    @Test fun modelJsonOmitsNullsAndRejectsBadIds() {
        val json = ModelDescription("m", fileBytes = 10).toJson()
        assertFalse(json.contains("block_count"))
        assertTrue(json.contains("\"file_bytes\":10"))
        assertFailsWith<ContractException> { ModelDescription("../etc", fileBytes = 1) }
        assertFailsWith<ContractException> { ModelDescription("m", fileBytes = null) }
    }
}

class ExecutionPolicyTest {
    @Test fun blankMeansPhoneLocal() {
        assertEquals(ExecutionTarget.PHONE_LOCAL, ExecutionPolicy.resolve(null))
        assertEquals(ExecutionTarget.PHONE_LOCAL, ExecutionPolicy.resolve("nope"))
    }

    @Test fun offDeviceNeedsConfirmation() {
        assertFailsWith<ContractException> { ExecutionPolicy.resolve("pc_hosted") }
        assertFailsWith<ContractException> { ExecutionPolicy.resolve("fleet_worker") }
        assertEquals(ExecutionTarget.PC_HOSTED, ExecutionPolicy.resolve("pc_hosted", ownerConfirmedOffDevice = true))
        assertEquals(ExecutionTarget.FLEET_WORKER, ExecutionPolicy.resolve("fleet_worker", ownerConfirmedOffDevice = true))
    }
}

class FleetResourcesTest {
    private val hello = """{"operations":{"hash_files":{"available":true,"granted":true}},"device_state":{"battery_percent":80,"charging":true,"thermal":"none"},"max_concurrent":1}"""
    private val resources = mapOf("schema" to 1, "profile" to "balanced", "ai_budget_bytes" to 3_000_000_000L, "inference_ready" to true)

    @Test fun attachIsAdditiveAndLeavesRequiredKeys() {
        val out = JsonLite.obj(FleetResources.attachJson(hello, resources))
        assertEquals(true, ((out["operations"] as Map<*, *>)["hash_files"] as Map<*, *>)["available"])
        assertEquals(80L, (out["device_state"] as Map<*, *>)["battery_percent"])
        assertEquals(1L, (out["vos_resources"] as Map<*, *>)["schema"])
        assertEquals(hello, FleetResources.attachJson(hello, null))
    }

    @Test fun rejectsWrongSchema() {
        assertFailsWith<IllegalArgumentException> { FleetResources.attach(emptyMap(), mapOf("schema" to 2)) }
    }
}

class UnavailableClientTest {
    @Test fun neverClaimsToBeAvailable() {
        assertFalse(UnavailableClient.available)
        assertEquals(0, UnavailableClient.contractVersion())
        val m = JsonLite.obj(UnavailableClient.requestModelLoad("owner_ui", "n", 1, "{}", "{}", "interactive"))
        assertEquals("denied", m["decision"])
        assertEquals("unavailable", m["code"])
    }
}

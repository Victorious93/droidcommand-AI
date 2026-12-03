package ai.droidcommand.app.localmodels

import ai.droidcommand.llm.local.ModelLoadDecision
import ai.droidcommand.victoriousos.Contract
import ai.droidcommand.victoriousos.GovernorGate
import ai.droidcommand.victoriousos.VictoriousOsClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VictoriousOsModelAdmissionTest {
    private class FakeRom : VictoriousOsClient {
        override val available = true
        var admissionJson = """{"decision":"admitted","context_tokens":1024,"requested_context_tokens":2048,"evict":[],"context_reduced":true}"""
        var failures = mutableListOf<String>()
        var loads = 0
        var lastPeak: Long? = null
        var unloads = 0

        override fun contractVersion() = Contract.pack()
        override fun capabilityReport() = "{}"
        override fun resources(nonce: String, sentAtMs: Long) = "{}"
        override fun requestModelLoad(
            initiator: String,
            nonce: String,
            sentAtMs: Long,
            modelJson: String,
            configJson: String,
            priority: String,
        ): String {
            assertTrue(modelJson.contains("file_bytes"))
            assertEquals("interactive", priority)
            return admissionJson
        }
        override fun reportLoaded(
            nonce: String,
            sentAtMs: Long,
            modelId: String,
            peakBytes: Long,
            residentBytes: Long,
            loadMs: Long,
            tokensPerSecond: Double,
        ): String {
            lastPeak = peakBytes
            loads++
            return """{"decision":"recorded"}"""
        }
        override fun reportLoadFailed(nonce: String, sentAtMs: Long, modelId: String, outcome: String, detail: String): String {
            failures.add(outcome)
            return """{"decision":"give_up","reason":"reported"}"""
        }
        override fun reportUnloaded(nonce: String, sentAtMs: Long, modelId: String): String {
            unloads++
            return """{"decision":"recorded"}"""
        }
        override fun setMemoryProfile(
            initiator: String,
            nonce: String,
            sentAtMs: Long,
            profile: String,
            persistAcrossReboot: Boolean,
            fleetDeviceId: String?,
        ) = "{}"
    }

    private fun admission(fake: FakeRom, connected: () -> Boolean = { true }) =
        VictoriousOsModelAdmission(GovernorGate(fake), connected)

    @Test
    fun `admitted context propagates and accounting reports unknown peak`() {
        val fake = FakeRom()
        val policy = admission(fake)
        val result = policy.decide("gguf-1", 4096L, "Q4_K_M", null, 2048)
        assertEquals(1024, assertIs<ModelLoadDecision.Accepted>(result).contextTokens)
        policy.onLoaded("gguf-1", 4096L, 150L)
        policy.onUnloaded("gguf-1")
        assertEquals(1, fake.loads)
        assertEquals(1, fake.unloads)
    }

    @Test
    fun `measured peak is passed to the governor`() {
        val fake = FakeRom()
        admission(fake).onLoadedMeasured("gguf-1", 4096L, 150L, 5_000_000_000L)
        assertEquals(5_000_000_000L, fake.lastPeak)
    }

    @Test
    fun `unmeasured peak is reported as unknown zero never a guess`() {
        val fake = FakeRom()
        admission(fake).onLoadedMeasured("gguf-1", 4096L, 150L, null)
        assertEquals(0L, fake.lastPeak)
        admission(fake).onLoadedMeasured("gguf-1", 4096L, 150L, -5L)
        assertEquals(0L, fake.lastPeak)
        fake.lastPeak = 99L
        admission(fake).onLoaded("gguf-1", 4096L, 150L)
        assertEquals(0L, fake.lastPeak)
    }

    @Test
    fun `unknown ROM safely falls back to the stock loader`() {
        val fake = FakeRom()
        val result = admission(fake) { false }.decide("gguf-1", 4096L, null, null, 2048)
        assertIs<ModelLoadDecision.Unavailable>(result)
        assertEquals(0, fake.loads)
    }

    @Test
    fun `governor required eviction is never executed automatically`() {
        val fake = FakeRom().apply {
            admissionJson = """{"decision":"admitted","context_tokens":1024,"requested_context_tokens":2048,"evict":["other-process-model"],"context_reduced":true}"""
        }
        val result = admission(fake).decide("gguf-1", 4096L, null, null, 2048)
        assertIs<ModelLoadDecision.Refused>(result)
        assertEquals(listOf("CANCELLED"), fake.failures)
    }

    @Test
    fun `ROM explicitly refusing a load is respected`() {
        val fake = FakeRom().apply {
            admissionJson = """{"decision":"rejected","code":"thermal","reason":"device hot"}"""
        }
        val result = admission(fake).decide("gguf-1", 4096L, null, null, 2048)
        assertTrue(assertIs<ModelLoadDecision.Refused>(result).reason.contains("hot"))
    }

    @Test
    fun `unauthenticated policy cannot be bypassed with unavailable fallback`() {
        val fake = FakeRom().apply {
            admissionJson = """{"decision":"denied","code":"unauthenticated","reason":"certificate invalid"}"""
        }
        assertIs<ModelLoadDecision.Refused>(admission(fake).decide("gguf-1", 4096L, null, null, 2048))
    }
}

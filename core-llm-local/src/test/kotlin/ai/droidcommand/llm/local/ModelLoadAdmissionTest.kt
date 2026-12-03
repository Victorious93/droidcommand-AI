package ai.droidcommand.llm.local

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ModelLoadAdmissionTest {
    private val bytes = "fake, integrity-checked GGUF bytes".toByteArray()
    private val dir = Files.createTempDirectory("load-policy").toFile()

    private val request = LlmRequest(null, listOf(Message(Role.USER, "hello")))

    private class Backend : InferenceBackend {
        override val kind = BackendKind.CPU
        var loadedContext = 0
        var loads = 0
        var unloads = 0
        var fail = false
        var failReason = "allocation failed"

        override fun load(modelPath: String, contextTokens: Int) {
            if (fail) throw InferenceException(failReason)
            loadedContext = contextTokens
            loads++
        }

        override fun generate(request: GenerationRequest, onToken: (String) -> Boolean) {
            onToken("ok")
        }

        override fun unload() {
            unloads++
        }
    }

    private class Advisor(var decision: ModelLoadDecision) : ModelLoadAdmission {
        var calls = 0
        var loaded = 0
        val failures = mutableListOf<String>()
        var unloaded = 0

        override fun decide(
            modelId: String,
            sizeBytes: Long,
            quantization: String?,
            metadata: GgufMetadata?,
            requestedContextTokens: Int,
        ): ModelLoadDecision {
            calls++
            return decision
        }

        var lastPeak: Long? = -1L

        override fun onLoaded(modelId: String, residentBytes: Long, loadMs: Long) {
            loaded++
        }

        override fun onLoadedMeasured(modelId: String, residentBytes: Long, loadMs: Long, peakBytes: Long?) {
            lastPeak = peakBytes
            super.onLoadedMeasured(modelId, residentBytes, loadMs, peakBytes)
        }

        override fun onLoadFailed(modelId: String, outcome: String, detail: String) {
            failures += outcome
        }

        override fun onUnloaded(modelId: String) {
            unloaded++
        }
    }

    private class FakeProbe(var samples: ArrayDeque<ProcessMemorySample?>, val resets: Boolean = false) : ProcessMemoryProbe {
        var reads = 0
        override fun read(): ProcessMemorySample? {
            reads++
            return samples.removeFirstOrNull()
        }

        override fun resetPeak() = resets
    }

    private fun provider(advisor: Advisor, backend: Backend, tampered: Boolean = false, probe: ProcessMemoryProbe? = null): LocalLlmProvider {
        val file = File(dir, "test.gguf")
        file.writeBytes(bytes)
        val repository = ModelRepository(dir).also {
            it.register(
                ModelMetadata(
                    "test",
                    "Test",
                    "test.gguf",
                    if (tampered) "0".repeat(64) else ModelRepository.sha256Hex(bytes.inputStream()),
                    2048,
                    bytes.size.toLong(),
                ),
            )
        }
        return LocalLlmProvider("test", repository, backend, admission = advisor, peakProbe = probe)
    }

    @Test
    fun `policy refusal never loads the native backend`() {
        val advisor = Advisor(ModelLoadDecision.Refused("thermal pressure"))
        val backend = Backend()
        val result = provider(advisor, backend).complete(request)
        assertTrue(assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error).message.contains("thermal"))
        assertEquals(0, backend.loads)
        assertEquals(0, advisor.loaded)
    }

    @Test
    fun `unavailable policy preserves stock native load`() {
        val advisor = Advisor(ModelLoadDecision.Unavailable)
        val backend = Backend()
        val provider = provider(advisor, backend)
        assertEquals(LlmResponse.Text("ok"), provider.complete(request))
        assertEquals(2048, backend.loadedContext)
        provider.close()
        assertEquals(0, advisor.loaded)
        assertEquals(0, advisor.unloaded)
    }

    @Test
    fun `smaller approved context is used with lifecycle accounting`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val backend = Backend()
        val provider = provider(advisor, backend)
        assertEquals(LlmResponse.Text("ok"), provider.complete(request))
        assertEquals(1024, backend.loadedContext)
        assertEquals(1, advisor.loaded)
        provider.complete(request)
        assertEquals(1, advisor.calls)
        provider.close()
        assertEquals(1, advisor.unloaded)
    }

    @Test
    fun `invalid context refuses and releases admission`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(4096))
        val backend = Backend()
        val result = provider(advisor, backend).complete(request)
        assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error)
        assertEquals(0, backend.loads)
        assertEquals(listOf("CANCELLED"), advisor.failures)
    }

    @Test
    fun `backend allocation failure reports failure without residency`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val backend = Backend().apply { fail = true }
        val result = provider(advisor, backend).complete(request)
        assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error)
        assertEquals(listOf("ALLOC_FAILED"), advisor.failures)
        assertEquals(0, advisor.loaded)
    }

    @Test
    fun `non-memory load failures do not increase memory-pressure calibration`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val backend = Backend().apply {
            fail = true
            failReason = "unsupported model architecture"
        }
        val result = provider(advisor, backend).complete(request)
        assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error)
        assertEquals(listOf("RUNTIME_ERROR"), advisor.failures)
    }

    @Test
    fun `tampered model never receives a governor reservation`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val result = provider(advisor, Backend(), tampered = true).complete(request)
        assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error)
        assertEquals(0, advisor.calls)
    }

    @Test
    fun `policy exceptions do not bypass a required admission`() {
        val backend = Backend()
        val advisor = object : ModelLoadAdmission {
            override fun decide(
                modelId: String,
                sizeBytes: Long,
                quantization: String?,
                metadata: GgufMetadata?,
                requestedContextTokens: Int,
            ): ModelLoadDecision = error("service rejected")

            override fun onLoaded(modelId: String, residentBytes: Long, loadMs: Long) = Unit

            override fun onLoadFailed(modelId: String, outcome: String, detail: String) = Unit

            override fun onUnloaded(modelId: String) = Unit
        }
        val file = File(dir, "test.gguf").apply { writeBytes(bytes) }
        val repository = ModelRepository(dir).also {
            it.register(ModelMetadata("test", "Test", file.name, ModelRepository.sha256Hex(bytes.inputStream()), 2048))
        }
        val result = LocalLlmProvider("test", repository, backend, admission = advisor).complete(request)
        assertIs<LlmError.ModelUnavailable>(assertIs<LlmResponse.Error>(result).error)
        assertEquals(0, backend.loads)
    }

    @Test
    fun `approved load reports the measured peak`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val probe = FakeProbe(ArrayDeque(listOf(ProcessMemorySample(100L, 90L), ProcessMemorySample(900L, 800L))))
        assertEquals(LlmResponse.Text("ok"), provider(advisor, Backend(), probe = probe).complete(request))
        assertEquals(900L, advisor.lastPeak)
        assertEquals(1, advisor.loaded)
    }

    @Test
    fun `unreadable memory reports unknown peak and the load still succeeds`() {
        val advisor = Advisor(ModelLoadDecision.Accepted(1024))
        val probe = FakeProbe(ArrayDeque(listOf(null, null)))
        assertEquals(LlmResponse.Text("ok"), provider(advisor, Backend(), probe = probe).complete(request))
        assertEquals(null, advisor.lastPeak)
        assertEquals(1, advisor.loaded)
    }

    @Test
    fun `stock path never touches the probe`() {
        val advisor = Advisor(ModelLoadDecision.Unavailable)
        val probe = FakeProbe(ArrayDeque(listOf(ProcessMemorySample(1L, 1L))))
        assertEquals(LlmResponse.Text("ok"), provider(advisor, Backend(), probe = probe).complete(request))
        assertEquals(0, probe.reads)
        assertEquals(0, advisor.loaded)
    }
}

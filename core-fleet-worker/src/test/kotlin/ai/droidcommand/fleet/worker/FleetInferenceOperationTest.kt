package ai.droidcommand.fleet.worker

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FleetInferenceOperationTest {
    private fun job(args: JsonObject, inputs: Map<String, ByteArray> = emptyMap()) = JobContext(
        "infer-test",
        1,
        File("build/test/fleet-in"),
        File("build/test/fleet-out"),
        args,
        inputs,
    )

    private fun args(model: String = "llama-3b", prompt: String = "Summarize the fleet status", maxTokens: Int? = null) =
        buildJsonObject {
            put("model_id", model)
            put("prompt", prompt)
            if (maxTokens != null) put("max_tokens", maxTokens)
        }

    @Test
    fun sensitiveRemoteOnlyAndNeverBatchApproved() {
        val op = FleetInferenceOperation(FleetLocalInference { _, _, _, _ -> "ok" })
        val spec = op.tool().spec
        assertEquals("inference.run", op.op)
        assertEquals("fleet.inference.run", spec.name)
        assertTrue(op.marksExecution)
        assertFalse(op.batchable)
        assertEquals(SecurityLevel.SENSITIVE, spec.securityLevel)
        assertTrue(spec.requiresConfirmation)
        assertEquals(setOf(Initiator.REMOTE), spec.requiredInitiator)
        assertFalse(spec.requiresRoot)
    }

    @Test
    fun validatesModelPromptAndTokenCountBeforeExecution() {
        var calls = 0
        val op = FleetInferenceOperation(
            FleetLocalInference { _, _, _, _ ->
                calls++
                "ok"
            },
        )
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args("../models/secret", "prompt"))) }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args(prompt = ""))) }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args(prompt = "x".repeat(8193)))) }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args(maxTokens = 0))) }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args(maxTokens = 513))) }
        val wrongType = buildJsonObject {
            put("model_id", "m")
            put("prompt", "hello")
            put("max_tokens", "256")
        }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(wrongType)) }
        assertFailsWith<IllegalArgumentException> { op.prepare(job(args(), mapOf("private" to byteArrayOf(1)))) }
        assertEquals(0, calls)
    }

    @Test
    fun noModelOrUntrustedInputNeverInvokesBackend() {
        var called = 0
        val op = FleetInferenceOperation(
            FleetLocalInference { _, _, _, _ ->
                called++
                "reply"
            },
        )
        val forged = mapOf("model_id" to "../../data", "prompt" to "hello", "max_tokens" to "256")
        assertIs<ToolResult.Failure>(op.tool().execute(forged))
        assertIs<ToolResult.Failure>(op.tool().execute(mapOf("model_id" to "m", "prompt" to "hi")))
        assertEquals(0, called)
    }

    @Test
    fun prepareAndExecutePassOnlyBoundedPromptToLocalEngine() {
        var seen: Triple<String, String, Int>? = null
        val op = FleetInferenceOperation(
            FleetLocalInference { modelId, prompt, maxTokens, cancelled ->
                assertFalse(cancelled())
                seen = Triple(modelId, prompt, maxTokens)
                "local inference reply"
            },
        )
        val prepared = op.prepare(job(args()))
        assertEquals("256", prepared["max_tokens"])
        val result = assertIs<ToolResult.Success>(op.tool().execute(prepared))
        assertEquals("local inference reply", result.output)
        assertEquals(Triple("llama-3b", "Summarize the fleet status", 256), seen)
    }

    @Test
    fun cancellationInterruptsGenerationAndNeverReturnsPartialTextAsSuccess() {
        var cancelled = false
        val op = FleetInferenceOperation(
            FleetLocalInference { _, _, _, stop ->
                cancelled = true
                assertTrue(stop())
                "partial response"
            },
        )
        val result = FleetCancellationScope.within({ cancelled }) {
            op.tool().execute(op.prepare(job(args())))
        }
        assertIs<ToolResult.Failure>(result)
        assertEquals("cancelled", result.reason)
        assertFalse(FleetCancellationScope.isCancelled())
    }

    @Test
    fun existingCancellationPreventsInferenceFromStarting() {
        var calls = 0
        val op = FleetInferenceOperation(
            FleetLocalInference { _, _, _, _ ->
                calls++
                "should not run"
            },
        )
        val result = FleetCancellationScope.within({ true }) {
            op.tool().execute(op.prepare(job(args())))
        }
        assertIs<ToolResult.Failure>(result)
        assertEquals(0, calls)
    }

    @Test
    fun cancellationScopesRestorePreviousPredicateEvenWhenToolThrows() {
        assertFalse(FleetCancellationScope.isCancelled())
        assertFailsWith<IllegalStateException> {
            FleetCancellationScope.within({ true }) {
                assertTrue(FleetCancellationScope.isCancelled())
                FleetCancellationScope.within({ false }) {
                    assertFalse(FleetCancellationScope.isCancelled())
                    error("test failure")
                }
            }
        }
        assertFalse(FleetCancellationScope.isCancelled())
    }

    @Test
    fun longResultsAreExplicitlyMarkedTruncated() {
        val op = FleetInferenceOperation(FleetLocalInference { _, _, _, _ -> "x".repeat(4000) })
        val result = op.result(job(args()), "x".repeat(4000))
        assertEquals(2000, result["output"]?.toString()?.length?.minus(2))
        assertEquals("true", result["truncated"].toString())
        assertEquals("false", op.result(job(args()), "ok")["truncated"].toString())
    }
}

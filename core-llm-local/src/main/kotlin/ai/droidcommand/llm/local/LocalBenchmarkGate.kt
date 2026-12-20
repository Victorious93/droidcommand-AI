package ai.droidcommand.llm.local

/**
 * Runs the on-phone warm benchmark only after a memory pre-check, and only when the owner started it.
 *
 * Never loads a model, never unloads the active model, never starts a PC request, and never falls back to the cloud.
 * [measure] is invoked only when the pre-check allows a warm run; the existing pool's warm path still no-ops when
 * nothing is loaded.
 */
data class LocalBenchmarkReport(
    val precheck: MemoryPrecheckResult,
    val sample: WarmBenchmarkSample?,
    val notice: String?,
    val actualBackend: BackendKind?,
    val fallbackFrom: BackendKind?,
    val unsupportedBackend: Boolean,
    val startedLoad: Boolean = false,
    val startedPcRequest: Boolean = false,
    val startedCloudFallback: Boolean = false,
    val measureInvoked: Boolean,
) {
    val claimsFits: Boolean get() = precheck.claimsFits
}

object LocalBenchmarkGate {
    fun run(
        request: MemoryPrecheckRequest,
        requestedBackend: BackendKind? = null,
        measure: () -> WarmBenchmarkSample?,
    ): LocalBenchmarkReport {
        val precheck = LocalModelMemoryPrecheck.assess(request)
        if (!precheck.allowWarmBenchmark) {
            return LocalBenchmarkReport(
                precheck = precheck,
                sample = null,
                notice = blockedNotice(precheck),
                actualBackend = null,
                fallbackFrom = null,
                unsupportedBackend = false,
                measureInvoked = false,
            )
        }
        val sample = try {
            measure()
        } catch (e: InferenceException) {
            return failed(precheck, requestedBackend, e.message)
        }
        if (sample == null) {
            return LocalBenchmarkReport(
                precheck = precheck,
                sample = null,
                notice = if (request.alreadyLoaded) {
                    "This test couldn't finish on the loaded model."
                } else {
                    "No sample. Get a reply from this model in on-device Chat, then try again. " +
                        "Chat's selected model was not changed."
                },
                actualBackend = null,
                fallbackFrom = null,
                unsupportedBackend = false,
                measureInvoked = true,
            )
        }
        val fallbackFrom = requestedBackend?.takeIf { it != sample.backend }
        val notice = fallbackFrom?.let { asked ->
            "Engine that ran: ${backendLabel(sample.backend)}. " +
                "${backendLabel(asked)} was requested, but this phone does not support it. " +
                "That is a fallback, not the requested engine."
        }
        return LocalBenchmarkReport(
            precheck = precheck,
            sample = sample,
            notice = notice,
            actualBackend = sample.backend,
            fallbackFrom = fallbackFrom,
            unsupportedBackend = fallbackFrom != null,
            measureInvoked = true,
        )
    }

    private fun failed(
        precheck: MemoryPrecheckResult,
        requestedBackend: BackendKind?,
        message: String?,
    ): LocalBenchmarkReport {
        val unsupported = message?.contains("unsupported", ignoreCase = true) == true
        val notice = if (unsupported) {
            val asked = requestedBackend?.let { backendLabel(it) } ?: "that engine"
            "This phone does not support $asked. The test did not load a model, start a PC request, or use the cloud."
        } else {
            "This test couldn't finish on the loaded model."
        }
        return LocalBenchmarkReport(
            precheck = precheck,
            sample = null,
            notice = notice,
            actualBackend = null,
            fallbackFrom = requestedBackend.takeIf { unsupported },
            unsupportedBackend = unsupported,
            measureInvoked = true,
        )
    }

    private fun blockedNotice(precheck: MemoryPrecheckResult): String {
        val why = when (precheck.verdict) {
            MemoryPrecheckVerdict.TOO_LARGE ->
                "The test did not load this model, unload the one already in memory, start a PC request, or use the cloud."
            MemoryPrecheckVerdict.UNAVAILABLE ->
                "The test did not load this model, because the memory estimate was not available. " +
                    "The model already in memory was left as it is. No PC request or cloud fallback was started."
            else ->
                "The test did not load this model."
        }
        return listOfNotNull(precheck.summary, precheck.suggestion, why).joinToString(" ")
    }

    internal fun backendLabel(kind: BackendKind): String = when (kind) {
        BackendKind.CPU -> "CPU"
        BackendKind.OPENCL -> "OpenCL"
        BackendKind.VULKAN -> "Vulkan"
    }
}

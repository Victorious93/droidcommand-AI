package ai.droidcommand.build

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Advisory VictorSuite inventory, not a build receipt or execution permission.
 * A successful parse can never certify a working toolchain.
 */
@Serializable
data class AndroidBuildReadinessReport(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("host_arch") val hostArch: String,
    @SerialName("requested_api") val requestedApi: Int,
    @SerialName("requested_build_tools") val requestedBuildTools: String,
    val checks: Map<String, String>,
    val status: String,
    @SerialName("execution_verified") val executionVerified: Boolean,
) {
    val unavailableChecks: Set<String>
        get() = checks.filterValues { it !in PRESENT }.keys

    companion object {
        private val REQUIRED = setOf("sdk", "android_jar", "aapt2", "d8", "apksigner", "zipalign", "java", "javac")
        private val PRESENT = setOf("present", "present_elf", "present_script")
        private val UNAVAILABLE = setOf(
            "missing",
            "not_executable",
            "invalid_elf",
            "unknown_host_arch",
            "architecture_mismatch",
            "unknown_format",
            "unreadable",
        )
        private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        private val architecturePattern = Regex("[A-Za-z0-9_-]{1,32}")

        /** Reject unknown, incomplete, contradictory or oversized reports. */
        fun parse(payload: String, expectedApi: Int, expectedBuildTools: String): AndroidBuildReadinessReport? {
            if (payload.length > 8192) return null
            val report = try {
                Json.decodeFromString<AndroidBuildReadinessReport>(payload)
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (report.schemaVersion != 1 || report.executionVerified) return null
            if (!architecturePattern.matches(report.hostArch)) return null
            if (report.requestedApi !in 1..999 || report.requestedApi != expectedApi) return null
            if (!versionPattern.matches(report.requestedBuildTools) || report.requestedBuildTools != expectedBuildTools) return null
            if (report.checks.keys != REQUIRED || report.checks.values.any { it !in PRESENT && it !in UNAVAILABLE }) return null
            val expectedStatus = if (report.unavailableChecks.isEmpty()) {
                "present_unverified"
            } else {
                "prerequisites_missing_or_incompatible"
            }
            return report.takeIf { it.status == expectedStatus }
        }
    }
}

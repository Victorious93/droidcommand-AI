package ai.droidcommand.build

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AndroidBuildReadinessReportTest {
    private val complete = """
        {
          "schema_version":1,"host_arch":"aarch64","requested_api":36,
          "requested_build_tools":"36.0.0",
          "checks":{"sdk":"present","android_jar":"present","aapt2":"present_elf",
          "d8":"present_script","apksigner":"present_script","zipalign":"present_elf",
          "java":"present_elf","javac":"present_elf"},
          "status":"present_unverified","execution_verified":false
        }
    """.trimIndent()

    private fun parse(payload: String) = AndroidBuildReadinessReport.parse(payload, 36, "36.0.0")

    @Test
    fun `presence never establishes build execution`() {
        val report = assertNotNull(parse(complete))
        assertFalse(report.executionVerified)
        assertEquals(emptySet(), report.unavailableChecks)
    }

    @Test
    fun `reports an incompatible binary`() {
        val payload = complete.replace(
            "\"aapt2\":\"present_elf\"",
            "\"aapt2\":\"architecture_mismatch\"",
        ).replace("present_unverified", "prerequisites_missing_or_incompatible")
        assertEquals(setOf("aapt2"), assertNotNull(parse(payload)).unavailableChecks)
    }

    @Test
    fun `rejects contradictory inventory`() {
        assertNull(parse(complete.replace("\"aapt2\":\"present_elf\"", "\"aapt2\":\"missing\"")))
    }

    @Test
    fun `rejects claims of execution`() {
        assertNull(parse(complete.replace("false", "true")))
    }

    @Test
    fun `rejects incorrect target versions`() {
        assertNull(AndroidBuildReadinessReport.parse(complete, 35, "36.0.0"))
        assertNull(AndroidBuildReadinessReport.parse(complete, 36, "35.0.0"))
    }

    @Test
    fun `rejects missing fields and unknown schema`() {
        assertNull(parse(complete.replace("\"sdk\":\"present\",", "")))
        assertNull(parse(complete.replace("\"schema_version\":1", "\"schema_version\":2")))
    }

    @Test
    fun `rejects malformed or oversized input`() {
        assertNull(parse("not JSON"))
        assertNull(parse(complete + " ".repeat(8192)))
    }
}

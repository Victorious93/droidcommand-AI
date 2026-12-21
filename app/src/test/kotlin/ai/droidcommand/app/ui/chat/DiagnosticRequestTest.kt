package ai.droidcommand.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagnosticRequestTest {
    private val report = listOf(
        "VictorRoot · System health",
        "Scan time (UTC) 2026-12-21T00:00:00Z",
        "Battery · Above 20%",
        "Thermal stress · Severe or higher",
        "  Do not forward this advice",
        "System RAM · Unavailable",
        "App storage volume · At least 1 GiB available",
        "SELinux · Enforcing",
        "Snapshot only. Unavailable readings cannot be assessed.",
    ).joinToString("\n")

    @Test
    fun onlyFiveObservationsReachTheModel() {
        val request = assertNotNull(diagnosticRequest(report))
        val text = request.messages.single().content
        assertEquals(5, text.lines().size)
        assertFalse("advice" in text)
        assertFalse("2026" in text)
        assertTrue("Unavailable" in text)
        assertTrue(request.tools.isEmpty())
    }

    @Test
    fun malformedInputIsRejected() {
        assertNull(diagnosticRequest(report.replace("Enforcing", "Enforcing /run")))
        assertNull(diagnosticRequest(report.replace("System RAM", "Battery")))
        assertNull(diagnosticRequest(report + "x".repeat(2049)))
        assertNull(diagnosticRequest(report.substringBefore("SELinux")))
    }

    @Test
    fun privateHandoffDropsUntrustedProseAndPreservesTheReviewedFields() {
        val normalized = assertNotNull(diagnosticHandoff(report.replace("Do not forward this advice", "payload")))
        assertFalse("payload" in normalized)
        assertFalse("2026" in normalized)
        assertEquals(normalized, diagnosticHandoff(normalized))
        assertEquals(diagnosticObservations(report), diagnosticObservations(normalized))
        assertNull(diagnosticHandoff(report.replace("Above 20%", "unexpected")))
        assertNull(diagnosticHandoff("ordinary share"))
    }

    @Test
    fun severeThermalStressTakesPriorityWithoutModelRanking() {
        val hot = report.replace("Above 20%", "20% or less, charging")
        assertEquals("COOL", recoveryOptions(hot).single().id)
        assertNull(rankingRequest(hot))
        assertNull(rankedStep(hot, "POWER"))
        assertTrue(recoveryOptions("bad report").isEmpty())
    }

    @Test
    fun onlyExactEligibleIdsAreAccepted() {
        val sample = report.replace("Severe or higher", "Light or moderate").replace("Enforcing", "Permissive")
        val ranking = assertNotNull(rankingRequest(sample))
        assertTrue(ranking.tools.isEmpty())
        assertFalse("advice" in ranking.messages.single().content)
        assertEquals("POLICY", rankedStep(sample, " POLICY\n")?.id)
        for (reply in listOf("POWER", "policy", "POLICY\nMONITOR", "POLICY extra", "x".repeat(49), "")) {
            assertNull(rankedStep(sample, reply))
        }
        val lowMemory = sample.replace("System RAM · Unavailable", "System RAM · Android reports low memory")
        assertNull(rankingRequest(lowMemory))
        assertTrue(recoveryOptions(lowMemory).any { it.id == "MEMORY" })
    }

    @Test
    fun unknownAndNormalReadingsNeverProduceARepair() {
        assertTrue(recoveryOptions(report.replace("Severe or higher", "No thermal stress reported")).isEmpty())
        val storage = report.replace("Severe or higher", "Unavailable").replace("At least 1 GiB available", "Less than 1 GiB available")
        assertEquals("SPACE", recoveryOptions(storage).single().id)
        assertNull(rankingRequest(storage))
    }
}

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
}

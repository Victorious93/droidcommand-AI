package ai.droidcommand.app.fleetworker

import ai.droidcommand.fleet.worker.BrokerStatus
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VictorSuiteSetupGuideTest {
    @Test
    fun `ready state still warns that owner must approve each shell`() {
        val result = VictorSuiteSetupGuide.from(BrokerStatus.ready())
        assertTrue(result.ready)
        assertTrue(result.nextStep.contains("on-device approval"))
    }

    @Test
    fun `missing app is not confused with usable permission`() {
        val result = VictorSuiteSetupGuide.from(BrokerStatus.of("not_installed", "not found"))
        assertFalse(result.ready)
        assertTrue(result.nextStep.contains("Install"))
    }

    @Test
    fun `older broker is a separate actionable state`() {
        val result = VictorSuiteSetupGuide.from(BrokerStatus.of("version_outdated", "no scopes"))
        assertFalse(result.ready)
        assertTrue(result.title.contains("update"))
    }

    @Test
    fun `missing trust scopes get exact owner setup instructions`() {
        for (state in listOf("untrusted", "permission_needed")) {
            val result = VictorSuiteSetupGuide.from(BrokerStatus.of(state, "needs trust"))
            assertFalse(result.ready)
            assertTrue(result.nextStep.contains("ai.droidcommand.app"))
            assertTrue(result.nextStep.contains("One-shot"))
            assertTrue(result.nextStep.contains("verifying its signing certificate"))
            assertTrue(result.nextStep.contains("Root is optional"))
        }
    }

    @Test
    fun `unexpected status fails closed without offering execution`() {
        val result = VictorSuiteSetupGuide.from(BrokerStatus.of("mystery", "raw broker error"))
        assertFalse(result.ready)
        assertTrue(result.nextStep.contains("No shell command"))
        assertFalse(result.nextStep.contains("raw broker error"))
    }
}

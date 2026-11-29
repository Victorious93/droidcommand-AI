package ai.droidcommand.app.fleet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrokerReadinessTest {
    @Test
    fun `old broker missing caller-aware status cannot advertise a shell`() {
        val status = BrokerReadiness.evaluate(
            hasCallerAuthorization = false,
            enabled = true,
            terminalAuthorized = true,
            oneShotAuthorized = true,
            rootAuthorized = true,
        )
        assertEquals("version_outdated", status.state)
        assertFalse(status.rootAllowed)
    }

    @Test
    fun `disabled shell broker is never ready even when trusted`() {
        val status = BrokerReadiness.evaluate(true, false, true, true, true)
        assertEquals("permission_needed", status.state)
    }

    @Test
    fun `either missing shell scope fails closed`() {
        assertEquals("permission_needed", BrokerReadiness.evaluate(true, true, false, true, false).state)
        assertEquals("permission_needed", BrokerReadiness.evaluate(true, true, true, false, false).state)
    }

    @Test
    fun `both granted scopes allow non-root terminal with owner review`() {
        val status = BrokerReadiness.evaluate(true, true, true, true, false)
        assertEquals("ready", status.state)
        assertFalse(status.rootAllowed)
    }

    @Test
    fun `root is only advertised when broker confirms separate root grant`() {
        val status = BrokerReadiness.evaluate(true, true, true, true, true)
        assertEquals("ready", status.state)
        assertTrue(status.rootAllowed)
    }
}

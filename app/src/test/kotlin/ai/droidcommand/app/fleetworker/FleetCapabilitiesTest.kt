package ai.droidcommand.app.fleetworker

import ai.droidcommand.fleet.worker.BrokerStatus
import ai.droidcommand.fleet.worker.LiveCapabilities
import ai.droidcommand.fleet.worker.LiveProtocol
import ai.droidcommand.fleet.worker.OperationState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Only capabilities backed by a live broker may reach VictorLinux. */
class FleetLiveCapabilitiesTest {
    @Test
    fun `no broker does not advertise a terminal`() {
        val report = FleetCapabilities.report(true, 80, true, 0, 1_000_000L)
        assertEquals(setOf(FleetCapabilities.HASH_FILES), report.operations.keys)
        assertFalse(report.root.available)
    }

    @Test
    fun `ready broker advertises user terminal requiring on-device owner interaction`() {
        val live = LiveCapabilities.operations(BrokerStatus.ready(), null, null)
        val report = FleetCapabilities.report(true, 80, true, 0, 1_000_000L, live)
        val terminal = report.operations.getValue(LiveProtocol.OP_ONESHOT)
        assertTrue(terminal.available)
        assertTrue(terminal.granted)
        assertTrue(terminal.ownerInteractionRequired)
        assertFalse(report.root.available)
    }

    @Test
    fun `unavailable broker never advertises a command executor`() {
        val live = LiveCapabilities.operations(
            BrokerStatus.of("permission_needed", "VictorSuite remote shell is disabled"),
            null,
            null,
        )
        val report = FleetCapabilities.report(true, null, null, null, null, live)
        assertFalse(report.operations.getValue(LiveProtocol.OP_TERMINAL).available)
        assertFalse(report.operations.getValue(LiveProtocol.OP_ONESHOT).granted)
        assertEquals("permission_needed", report.operations.getValue(LiveProtocol.OP_ONESHOT).status)
        assertTrue(report.operations.getValue(FleetCapabilities.HASH_FILES).available)
    }

    @Test
    fun `worker disabled masks live terminal access even if broker is trusted`() {
        val live = LiveCapabilities.operations(BrokerStatus.ready(root = true), null, null)
        val report = FleetCapabilities.report(false, 80, false, 0, 1_000_000L, live)
        val terminal = report.operations.getValue(LiveProtocol.OP_TERMINAL)
        val oneShot = report.operations.getValue(LiveProtocol.OP_ONESHOT)
        assertFalse(terminal.available)
        assertFalse(terminal.granted)
        assertFalse(oneShot.available)
        assertFalse(oneShot.granted)
        assertFalse(report.root.available)
    }

    @Test
    fun `external live status cannot override hash files or worker permission`() {
        val attack = mapOf(FleetCapabilities.HASH_FILES to OperationState(available = false, granted = true))
        val report = FleetCapabilities.report(false, 80, true, null, null, attack)
        val hashing = report.operations.getValue(FleetCapabilities.HASH_FILES)
        assertTrue(hashing.available)
        assertFalse(hashing.granted)
    }
}

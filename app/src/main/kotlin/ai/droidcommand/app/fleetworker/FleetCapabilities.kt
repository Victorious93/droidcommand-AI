package ai.droidcommand.app.fleetworker

import ai.droidcommand.fleet.worker.CapabilityReport
import ai.droidcommand.fleet.worker.DeviceState
import ai.droidcommand.fleet.worker.OperationState
import ai.droidcommand.fleet.worker.RootState

/**
 * What this phone tells the coordinator it can do, built from plain readings so it is testable without a device.
 * App-private hashing remains available independently. Live broker capabilities are supplied only after
 * probing VictorSuite on this phone; they cannot override the hash_files operation. Root grants are never inferred.
 */
object FleetCapabilities {
    const val HASH_FILES = "hash_files"

    fun report(
        workerEnabled: Boolean,
        batteryPercent: Int?,
        charging: Boolean?,
        thermalStatus: Int?,
        freeBytes: Long?,
        liveOperations: Map<String, OperationState> = emptyMap(),
    ): CapabilityReport =
        CapabilityReport(
            operations = liveOperations.filterKeys { it != HASH_FILES }.mapValues { (_, op) ->
                if (workerEnabled) {
                    op
                } else {
                    op.copy(
                        available = false,
                        granted = false,
                        reason = "Fleet worker is disabled by the owner",
                        status = "permission_needed",
                        detail = "Enable the fleet worker in DroidCommand-AI",
                    )
                }
            } + (HASH_FILES to OperationState(available = true, granted = workerEnabled)),
            root = RootState(),
            device = DeviceState(
                batteryPercent = batteryPercent?.takeIf { it in 0..100 },
                charging = charging,
                thermal = thermalName(thermalStatus),
                freeStorageBytes = freeBytes?.takeIf { it >= 0 },
            ),
            maxConcurrent = 1,
        )

    /** `PowerManager.THERMAL_STATUS_*` (0..6) to the protocol's names; anything else, or no reading, is "unknown". */
    fun thermalName(status: Int?): String = when (status) {
        0 -> "none"
        1 -> "light"
        2 -> "moderate"
        3 -> "severe"
        4 -> "critical"
        5 -> "emergency"
        6 -> "shutdown"
        else -> "unknown"
    }
}

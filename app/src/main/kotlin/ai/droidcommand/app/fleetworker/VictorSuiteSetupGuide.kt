package ai.droidcommand.app.fleetworker

import ai.droidcommand.fleet.worker.BrokerStatus

/**
 * Owner-facing diagnosis for an explicit, read-only VictorSuite broker check.
 * A ready broker only means that this app may ASK for a shell: VictorSuite must
 * still approve every requested session. No status grants execution.
 */
internal object VictorSuiteSetupGuide {
    data class Result(val title: String, val nextStep: String, val ready: Boolean)

    fun from(status: BrokerStatus): Result = when (status.state) {
        "ready" -> Result(
            "VictorSuite broker ready",
            "This phone can receive terminal and one-shot requests. Each request still requires on-device approval in VictorSuite.",
            true,
        )
        "not_installed" -> Result(
            "VictorSuite not installed",
            "Install a compatible, correctly signed VictorSuite build and try the check again.",
            false,
        )
        "version_outdated" -> Result(
            "VictorSuite update needed",
            "Install a VictorSuite build with the caller-aware shell broker, then check again.",
            false,
        )
        "permission_needed", "untrusted" -> Result(
            "VictorSuite permission required",
            "Open VictorSuite → left drawer → Remote shell access. Enable requests, trust ai.droidcommand.app after verifying its signing certificate, and grant Terminal and One-shot scopes. Root is optional and separate.",
            false,
        )
        else -> Result(
            "VictorSuite connection unavailable",
            "Open VictorSuite, check that its shell broker is enabled, and retry. No shell command will be sent during this check.",
            false,
        )
    }
}

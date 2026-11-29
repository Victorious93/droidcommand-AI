package ai.droidcommand.app.fleet

import ai.droidcommand.fleet.worker.BrokerStatus

/**
 * Fail-closed interpretation of VictorSuite's Binder-caller-specific capabilities.
 * An installed and enabled broker is not sufficient without both granted scopes.
 */
internal object BrokerReadiness {
    fun evaluate(
        hasCallerAuthorization: Boolean,
        enabled: Boolean,
        terminalAuthorized: Boolean,
        oneShotAuthorized: Boolean,
        rootAuthorized: Boolean,
    ): BrokerStatus = when {
        !hasCallerAuthorization ->
            BrokerStatus.of("version_outdated", "Update VictorSuite to a broker that reports caller permissions")
        !enabled ->
            BrokerStatus.of("permission_needed", "Switch on Remote shell access in VictorSuite")
        !terminalAuthorized || !oneShotAuthorized ->
            BrokerStatus.of(
                "permission_needed",
                "Trust DroidCommand's certificate and grant Terminal and One-shot scopes in VictorSuite",
            )
        else -> BrokerStatus.ready(rootAuthorized)
    }
}

package ai.droidcommand.app.phonesecurity

import ai.droidcommand.fleet.messenger.IslandWipeState
import ai.droidcommand.root.SuClientFamily
import ai.droidcommand.root.SuClientReport
import ai.droidcommand.security.CheckResult
import ai.droidcommand.security.PhoneSecurityFinding

/**
 * The Phone security page's root and Island rows, in plain words. Pure, so it is tested on the JVM. Both checks only
 * run when the owner taps them: the root check goes through VictorSuite (which asks Allow on its own screen) and the
 * Island check asks VictorLaunch for its read-only wipe status.
 */
object FleetSecurityRows {
    fun root(report: SuClientReport?): PhoneSecurityFinding = when {
        report == null -> PhoneSecurityFinding("root", "Root", CheckResult.INFO, "Tap Check root. VictorSuite asks you to allow it first.")
        report.family == SuClientFamily.UNAVAILABLE -> PhoneSecurityFinding(
            "root",
            "Root",
            CheckResult.UNKNOWN,
            "Couldn't check: ${report.reason ?: "the su check didn't run"}. A phone without root also answers this way.",
        )
        report.family == SuClientFamily.UNKNOWN -> PhoneSecurityFinding(
            "root",
            "Root",
            CheckResult.INFO,
            "su answered, but with a reply this app doesn't recognize.",
        )
        else -> PhoneSecurityFinding(
            "root",
            "Root",
            CheckResult.INFO,
            "Rooted with ${report.family.label}${report.version?.let { " $it" } ?: ""}, as its su reports itself.",
        )
    }

    fun island(state: IslandWipeState?, problem: String?): PhoneSecurityFinding = when {
        problem != null -> PhoneSecurityFinding("island", "Island", CheckResult.UNKNOWN, "Couldn't read VictorLaunch: $problem.")
        state == null -> PhoneSecurityFinding("island", "Island", CheckResult.INFO, "Tap Check Island to ask VictorLaunch.")
        !state.available -> PhoneSecurityFinding("island", "Island", CheckResult.INFO, "VictorLaunch reports that the Island controls aren't available on this phone.")
        !state.workProfile -> PhoneSecurityFinding("island", "Island", CheckResult.INFO, "No Island profile is set up in VictorLaunch.")
        state.wipePending -> PhoneSecurityFinding("island", "Island", CheckResult.ATTENTION, "Island is set up, and a wipe is pending. ${switches(state)}")
        else -> PhoneSecurityFinding("island", "Island", CheckResult.GOOD, "Island is set up. ${switches(state)}")
    }

    private fun switches(s: IslandWipeState): String {
        val timer = if (s.enabled) "on (${s.timeoutHours} hours)" else "off"
        val remote = if (s.remoteWipeEnabled) "on" else "off"
        val phone = if (s.phoneWipeEnabled) "on" else "off"
        return "Inactivity wipe $timer, remote wipe $remote, whole-phone wipe $phone."
    }
}

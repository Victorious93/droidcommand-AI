package ai.droidcommand.app.root

import ai.droidcommand.fleet.worker.BrokerOneShot
import ai.droidcommand.root.SuClientCheck
import ai.droidcommand.root.SuClientFamily
import ai.droidcommand.root.SuClientReport
import ai.droidcommand.root.parseSuClientResponse

/**
 * The app's `su -v` check. VictorSuite runs it, never DroidCommand's own process: it needs VictorSuite's privileged switch and
 * the Privileged scope for this app, and the owner approves the exact command on VictorSuite's screen each time.
 * The answer is still only the root manager's own label, a diagnostic, never an access decision.
 */
class VictorSuiteSuClientCheck(private val oneShot: () -> BrokerOneShot) : SuClientCheck {
    override fun detect(): SuClientReport = toReport(oneShot().run(COMMAND, "root", maxStdoutChars = MAX_REPLY_CHARS + 1))

    internal companion object {
        const val COMMAND = "su -v"
        const val MAX_REPLY_CHARS = 128

        fun toReport(o: BrokerOneShot.Outcome): SuClientReport =
            when (o) {
                is BrokerOneShot.Outcome.Exited -> when {
                    o.status != 0 -> unavailable("su -v exited with status ${o.status}")
                    o.truncated || o.stdout.length > MAX_REPLY_CHARS -> unavailable("su -v replied with more than $MAX_REPLY_CHARS characters")
                    o.stdout.isEmpty() -> unavailable("su -v gave no reply")
                    else -> parseSuClientResponse(o.stdout)
                }
                is BrokerOneShot.Outcome.NotRun -> unavailable(o.reason)
                is BrokerOneShot.Outcome.Declined -> unavailable("it was declined in VictorSuite")
                BrokerOneShot.Outcome.TimedOut -> unavailable("VictorSuite got no answer in time")
            }

        private fun unavailable(why: String) = SuClientReport(SuClientFamily.UNAVAILABLE, null, why)
    }
}

package ai.droidcommand.fleet.worker

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs one fixed one-shot command on this phone through VictorSuite's shell broker and waits for it to finish.
 *
 * The command never runs in DroidCommand's own process: VictorSuite checks this app's signing certificate and granted scopes,
 * shows the owner the exact command, and runs it only after the owner approves on its own screen. A root command also needs
 * VictorSuite's privileged switch and the Privileged scope. There is no fallback path: when VictorSuite is missing, not ready
 * or refuses, the outcome says so and nothing else runs.
 */
class BrokerOneShot(
    private val broker: ShellBrokerClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    sealed class Outcome {
        /** The command ran and exited. [stdout] is capped at the run's limit; [truncated] says whether more came. */
        data class Exited(val status: Int, val stdout: String, val truncated: Boolean) : Outcome()

        /** Nothing ran. [reason] is VictorSuite's or this phone's own words, safe to show the owner. */
        data class NotRun(val reason: String) : Outcome()

        /** The owner declined on VictorSuite's screen. */
        data class Declined(val reason: String?) : Outcome()

        /** No answer in time; VictorSuite was asked to close the session. */
        object TimedOut : Outcome()
    }

    /**
     * [privilege] is "user" or "root". [waitMillis] covers the owner's approval and the run; it is also the request's expiry.
     * Blocking: call off the main thread.
     */
    fun run(command: String, privilege: String, waitMillis: Long = 90_000, maxStdoutChars: Int = 4_096): Outcome {
        require(privilege in LiveProtocol.PRIVILEGES) { "privilege must be user or root" }
        require(command.isNotBlank()) { "command must not be blank" }
        val st = broker.status()
        if (st.state != "ready") return Outcome.NotRun("VictorSuite: ${st.state.replace('_', ' ')}${st.detail?.let { " — $it" } ?: ""}")
        if (privilege == "root" && !st.rootAllowed) return Outcome.NotRun("privileged shells are not granted to DroidCommand in VictorSuite")

        val sid = "local-" + newId()
        val nonce = newId()
        val expires = clock() + waitMillis
        val expectBinding = LiveProtocol.terminalBindingHash(sid, TARGET, PEER, privilege, "oneshot", command, nonce)
        val done = CountDownLatch(1)
        val out = StringBuilder()
        var truncated = false
        var exit: Int? = null
        var endState: String? = null
        var endReason: String? = null
        var bindingOk = true
        val lock = Any()
        val listener = object : BrokerListener {
            override fun onState(state: String, reason: String?, binding: String?) {
                synchronized(lock) {
                    when (state) {
                        "open" -> if (binding != expectBinding) {
                            bindingOk = false
                            endState = "failed"
                            endReason = "VictorSuite approved different parameters"
                            done.countDown()
                        }
                        "denied", "revoked", "expired", "failed", "closed" -> {
                            if (endState == null) {
                                endState = state
                                endReason = reason
                            }
                            done.countDown()
                        }
                    }
                }
            }

            override fun onOutput(data: ByteArray, channel: String) {
                if (channel != "stdout" && channel != "tty") return
                synchronized(lock) {
                    val room = maxStdoutChars - out.length
                    val text = String(data, Charsets.UTF_8)
                    if (text.length > room) {
                        out.append(text, 0, room.coerceAtLeast(0))
                        truncated = true
                    } else {
                        out.append(text)
                    }
                }
            }

            override fun onExit(status: Int) {
                synchronized(lock) { exit = status }
            }
        }
        val ack = broker.open(BrokerRequest(sid, PEER, TARGET, "oneshot", privilege, command, 80, 24, nonce, expires, expectBinding), listener)
        if (ack is BrokerOpen.Rejected) return Outcome.NotRun("VictorSuite refused: ${ack.reason}")
        if (!done.await(waitMillis, TimeUnit.MILLISECONDS)) {
            broker.close(sid, "no answer in time")
            return Outcome.TimedOut
        }
        synchronized(lock) {
            if (!bindingOk) {
                broker.close(sid, "binding mismatch")
                return Outcome.NotRun(endReason ?: "binding mismatch")
            }
            val code = exit
            return when {
                endState == "denied" -> Outcome.Declined(endReason)
                code != null -> Outcome.Exited(code, out.toString(), truncated)
                else -> Outcome.NotRun("VictorSuite: ${endState ?: "closed"}${endReason?.let { " — $it" } ?: ""}")
            }
        }
    }

    companion object {
        /** What VictorSuite's approval screen shows as the requester and the place it runs. */
        const val PEER = "DroidCommand on this phone"
        const val TARGET = "this phone"
    }
}

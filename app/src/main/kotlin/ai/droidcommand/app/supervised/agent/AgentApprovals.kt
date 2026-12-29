package ai.droidcommand.app.supervised.agent

import ai.droidcommand.app.supervised.DcaAccessibilityService
import ai.droidcommand.screen.agentbridge.OwnerAnswer
import ai.droidcommand.screen.agentbridge.OwnerApprover
import ai.droidcommand.screen.agentbridge.PhoneAgentBridge
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.SupervisedLimits
import android.content.Context
import android.content.Intent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Owner decisions for coding-agent phone control. A request opens [AgentApprovalActivity] on top of whatever is on
 * screen and blocks the calling (server) thread until the owner taps Allow or Deny, presses Back (Deny), or the time
 * runs out (no answer, nothing runs). Each request is answered once; the screen closes itself when its request is gone.
 *
 * The activity is started from the accessibility service's context when it is connected, because Android lets an app
 * with a system-bound accessibility service open an activity from the background (it is needed anyway to read and
 * tap the screen).
 */
object AgentApprovals {
    data class Request(val id: String, val client: String, val title: String, val body: String, val target: String?)

    private class Pending(val request: Request) {
        val latch = CountDownLatch(1)

        @Volatile var answer: OwnerAnswer = OwnerAnswer.TIMED_OUT
    }

    private val pending = ConcurrentHashMap<String, Pending>()

    fun request(id: String): Request? = pending[id]?.request

    /** From the approval screen. False when the request already ended. */
    fun decide(id: String, answer: OwnerAnswer): Boolean {
        val p = pending[id] ?: return false
        synchronized(p) {
            if (p.latch.count == 0L) return false
            p.answer = answer
            p.latch.countDown()
        }
        return true
    }

    fun ask(context: Context, request: Request, timeoutMs: Long): OwnerAnswer {
        val p = Pending(request)
        pending[request.id] = p
        try {
            val launcher = DcaAccessibilityService.current ?: context
            val intent = Intent(context, AgentApprovalActivity::class.java)
                .putExtra(AgentApprovalActivity.EXTRA_ID, request.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            try {
                launcher.startActivity(intent)
            } catch (_: Exception) {
                return OwnerAnswer.TIMED_OUT // the owner was never asked, so nothing may run
            }
            p.latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            return synchronized(p) {
                if (p.latch.count > 0) p.latch.countDown()
                p.answer
            }
        } catch (_: InterruptedException) {
            return OwnerAnswer.TIMED_OUT
        } finally {
            pending.remove(request.id)
        }
    }

    fun approver(context: Context): OwnerApprover = object : OwnerApprover {
        override fun approveSession(client: String, timeoutMs: Long): OwnerAnswer = ask(
            context,
            Request(
                id = UUID.randomUUID().toString(),
                client = client,
                title = "Let $client use your screen?",
                body = "$client, a coding agent in your terminal, asks to read this phone's screen and propose steps. " +
                    "What it reads is sent to that agent's AI provider. You are asked again before every step. " +
                    "Screens with passwords, sign-in codes, payments, permission prompts or Send, Pay and Delete buttons " +
                    "are never shown to it. This ends after ${PhoneAgentBridge.SESSION_IDLE_MS / 60_000} minutes without " +
                    "a request, after ${SupervisedLimits.MAX_STEPS} steps, or when you tap Deny on a step.",
                target = null,
            ),
            timeoutMs,
        )

        override fun approveStep(client: String, step: PendingStep, timeoutMs: Long): OwnerAnswer = ask(
            context,
            Request(
                id = UUID.randomUUID().toString(),
                client = client,
                title = "Let $client do this step?",
                body = step.approvalText(),
                target = step.observation.packageName.ifBlank { null },
            ),
            timeoutMs,
        )
    }

    /** Emergency stop: every waiting Allow/Deny is a Deny so nothing runs. */
    fun cancelAll() {
        pending.values.forEach { p ->
            synchronized(p) {
                if (p.latch.count > 0L) {
                    p.answer = OwnerAnswer.DENIED
                    p.latch.countDown()
                }
            }
        }
    }

    /** Test hook: the id of the request now waiting, if any. */
    fun waitingIds(): List<String> = pending.keys.toList()
}

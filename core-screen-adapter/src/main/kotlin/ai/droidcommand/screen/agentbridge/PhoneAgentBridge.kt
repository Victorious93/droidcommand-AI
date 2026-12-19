package ai.droidcommand.screen.agentbridge

import ai.droidcommand.screen.supervised.AfterObservation
import ai.droidcommand.screen.supervised.AfterPlan
import ai.droidcommand.screen.supervised.ApproveDecision
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.ElementMatcher
import ai.droidcommand.screen.supervised.ExcludedPackages
import ai.droidcommand.screen.supervised.HandBackDetector
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.RecordedTarget
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.SupervisedLimits
import ai.droidcommand.screen.supervised.SupervisedReceipt
import ai.droidcommand.screen.supervised.SupervisedRun
import ai.droidcommand.screen.supervised.SupervisedStepLog
import java.util.concurrent.locks.ReentrantLock

/** The owner's answer on this phone. Only [ALLOWED] lets anything happen. */
enum class OwnerAnswer { ALLOWED, DENIED, TIMED_OUT }

/**
 * Asks the phone's owner, on the phone, and blocks until they answer or [timeoutMs] passes. The Android side shows a
 * full-screen card; a test answers directly. Never answered from the network.
 */
interface OwnerApprover {
    /** "Let [client] see this phone's screen and propose steps?" for one session. */
    fun approveSession(client: String, timeoutMs: Long): OwnerAnswer

    /** "Let [client] do this one step?" */
    fun approveStep(client: String, step: PendingStep, timeoutMs: Long): OwnerAnswer
}

/** What a tool call returns to the coding agent. [refused] marks an MCP tool error. */
data class BridgeReply(val text: String, val refused: Boolean = false)

/**
 * Lets a coding agent on this phone (Claude Code in Termux, through [PhoneMcpProtocol]) read the screen and propose
 * one step at a time, behind the same gate as supervised phone control:
 *
 * - nothing works unless the owner's switch ([enabled]) is on and a screen backend is available;
 * - the first read of a session needs the owner's Allow on the phone, because the screen's text then leaves the phone
 *   for the agent's model provider; a session ends after [sessionIdleMs] without a call, [SupervisedLimits.MAX_STEPS]
 *   steps, an owner Deny on a step, or `phone_end`;
 * - DroidCommand's own screens are never shown (they hold keys, settings and the approval cards);
 * - screens that [HandBackDetector] hands back (passwords, sign-in codes, payments, permission and settings screens,
 *   excluded and own-app screens, Delete/Send/Pay-style buttons) are not shown to the agent at all;
 * - every step is parsed by the supervised planner, runs through a [SupervisedRun] (approval by step id, timeouts,
 *   hand-back checks before and after approval) and needs the owner's Allow; after the Allow the screen is read again
 *   and the step runs only if its target is still there, matched by identity, never by coordinates alone;
 * - each proposal, answer and result goes to [stepLog].
 *
 * One call at a time: a second call while one waits for the owner is refused, not queued.
 */
class PhoneAgentBridge(
    private val enabled: () -> Boolean,
    private val access: PhoneScreenAccess,
    private val approver: OwnerApprover,
    private val stepLog: SupervisedStepLog? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val sessionIdleMs: Long = SESSION_IDLE_MS,
    private val approvalTimeoutMs: Long = SupervisedLimits.STEP_TIMEOUT_MS - 5_000,
    private val settleMs: Long = SETTLE_MS,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val lock = ReentrantLock()
    private var session: Session? = null

    private class Session(val id: String, val client: String, var lastCallMs: Long) {
        var steps = 0
        var lastObservation: ScreenObservation? = null
        var observedAtMs = 0L
    }

    fun readScreen(client: String): BridgeReply = guarded { readLocked(cleanClient(client)) }

    /** [fields] are the tool arguments as text: action, reason, and element / text / direction / package. */
    fun act(client: String, fields: Map<String, String>): BridgeReply = guarded { actLocked(cleanClient(client), fields) }

    fun end(reason: String = "The coding agent ended the session."): BridgeReply = guarded {
        val had = session != null
        session = null
        BridgeReply(if (had) "Session ended. $reason" else "There was no session.")
    }

    /** True while an owner-approved session is live (for the app's status line). */
    fun sessionActive(): Boolean = lock.withTryLock { liveSession() != null } ?: true

    private fun guarded(block: () -> BridgeReply): BridgeReply {
        if (!lock.tryLock()) return BridgeReply("Another phone request is waiting for the owner. Try again after it finishes.", refused = true)
        return try {
            if (!enabled()) {
                session = null
                BridgeReply(OFF_MESSAGE, refused = true)
            } else {
                block()
            }
        } finally {
            lock.unlock()
        }
    }

    private fun readLocked(client: String): BridgeReply {
        if (!access.isAvailable()) return BridgeReply(access.unavailableMessage(), refused = true)
        val s = liveSession()?.takeIf { it.client == client } ?: openSession(client) ?: return BridgeReply(
            "The owner did not allow $client to see this phone's screen. Nothing was read. Do not retry unless they ask you to.",
            refused = true,
        )
        s.lastCallMs = nowMs()
        val observation = when (val c = captureAwayFromOwnApp()) {
            is CaptureResult.Failed -> return BridgeReply("Could not read the screen: ${c.reason}", refused = true)
            is CaptureResult.Ok -> c.observation
        }
        if (ExcludedPackages.isOwnApp(observation.packageName)) {
            s.lastObservation = null
            return BridgeReply(
                "DroidCommand's own screen is never shown to coding agents. Ask the owner to switch to the app they want help with.",
                refused = true,
            )
        }
        HandBackDetector.inspect(observation)?.let { finding ->
            s.lastObservation = null
            return BridgeReply("${finding.reason} The screen is not shown to you. Tell the owner this step is theirs.", refused = true)
        }
        s.lastObservation = observation
        s.observedAtMs = nowMs()
        return BridgeReply(
            buildString {
                appendLine("Steps used: ${s.steps} of ${SupervisedLimits.MAX_STEPS}. Each step needs the owner's Allow on the phone.")
                append(observation.labelledForModel())
            },
        )
    }

    private fun actLocked(client: String, fields: Map<String, String>): BridgeReply {
        val s = liveSession()?.takeIf { it.client == client }
            ?: return BridgeReply("No session. Call phone_read_screen first; the owner allows the session on the phone.", refused = true)
        s.lastCallMs = nowMs()
        val observed = s.lastObservation?.takeIf { nowMs() - s.observedAtMs <= SupervisedLimits.STEP_TIMEOUT_MS }
            ?: return BridgeReply("Read the screen again first (phone_read_screen); a step only applies to the screen you just read.", refused = true)
        s.lastObservation = null // every step is planned against a fresh read
        if (s.steps >= SupervisedLimits.MAX_STEPS) {
            session = null
            return BridgeReply("The session reached ${SupervisedLimits.MAX_STEPS} steps and ended. The owner can allow a new one.", refused = true)
        }

        val gate = SupervisedRun(enabled = enabled, maxSteps = 1, nowMs = nowMs)
        gate.start("Requested by $client")
        when (val seen = gate.ingestObservation(observed)) {
            is AfterObservation.AskModel -> Unit
            is AfterObservation.HandBack -> return BridgeReply("${seen.reason} Tell the owner this step is theirs.", refused = true)
            else -> return BridgeReply("The step could not start: ${seen.describe()}", refused = true)
        }
        val pending = when (val plan = gate.ingestModelFields(fields, observed)) {
            is AfterPlan.AwaitingApproval -> plan.pending
            is AfterPlan.Finished -> {
                session = null
                return BridgeReply("Finished: ${plan.reason}. The session is closed.")
            }
            is AfterPlan.HandBack -> {
                log(s, plan.reason, "hand_back", "not run")
                return BridgeReply("${plan.reason} Tell the owner this step is theirs.", refused = true)
            }
            is AfterPlan.Invalid -> return BridgeReply("That step is not valid: ${plan.reason}", refused = true)
            else -> return BridgeReply("The step could not be planned: ${plan.describe()}", refused = true)
        }

        when (approver.approveStep(client, pending, approvalTimeoutMs)) {
            OwnerAnswer.DENIED -> {
                gate.stop("Owner denied")
                log(s, pending.action.summary(), "denied", "not run")
                session = null // a Deny ends the session; the next read asks the owner again
                return BridgeReply("The owner tapped Deny. Nothing was done and the session ended. Ask them what they want first.", refused = true)
            }
            OwnerAnswer.TIMED_OUT -> {
                gate.stop("Owner did not answer")
                log(s, pending.action.summary(), "timed_out", "not run")
                return BridgeReply("The owner did not answer in time. Nothing was done.", refused = true)
            }
            OwnerAnswer.ALLOWED -> Unit
        }
        val toRun = when (val ok = gate.approve(pending.id)) {
            is ApproveDecision.Run -> ok.pending.action
            is ApproveDecision.Denied -> {
                log(s, pending.action.summary(), "allowed", "not run: ${ok.reason}")
                return BridgeReply("Allowed, but not run: ${ok.reason}", refused = true)
            }
        }
        val final = recheck(toRun, observed)
        if (final == null) {
            gate.executed(false, "The screen changed after the owner's Allow.")
            log(s, pending.action.summary(), "allowed", "not run: screen changed")
            return BridgeReply("The screen changed after the owner's Allow, so nothing was done. Read the screen again.", refused = true)
        }
        if (final is Refusal) {
            gate.executed(false, final.reason)
            log(s, pending.action.summary(), "allowed", "not run: ${final.reason}")
            return BridgeReply("${final.reason} Nothing was done.", refused = true)
        }
        val action = (final as Ready).action
        val result = access.perform(action)
        s.steps += 1
        return when (result) {
            is PerformResult.Ok -> {
                gate.executed(true, result.detail)
                log(s, action.summary(), "allowed", "ok: ${result.detail}")
                BridgeReply("Done: ${action.summary()} (${result.detail}). Read the screen again before the next step.")
            }
            is PerformResult.Failed -> {
                gate.executed(false, result.reason)
                log(s, action.summary(), "allowed", "failed: ${result.reason}")
                BridgeReply("The step failed: ${result.reason}", refused = true)
            }
        }
    }

    private sealed class Recheck
    private data class Ready(val action: PhoneAction) : Recheck()
    private data class Refusal(val reason: String) : Recheck()

    /**
     * After the owner's Allow: wait until the screen the step was planned on is back in front (the approval card was
     * over it), then check the step still applies. Null means the screen did not come back.
     */
    private fun recheck(action: PhoneAction, planned: ScreenObservation): Recheck? {
        val deadline = nowMs() + settleMs
        var fresh: ScreenObservation? = null
        while (true) {
            val c = access.capture()
            if (c is CaptureResult.Ok && c.observation.packageName == planned.packageName) {
                fresh = c.observation
                break
            }
            if (nowMs() >= deadline) break
            sleep(SETTLE_POLL_MS)
        }
        val now = fresh ?: return if (action is PhoneAction.Home || action is PhoneAction.OpenApp) Ready(action) else null
        val moved = when (action) {
            is PhoneAction.Tap -> {
                val target = planned.element(action.elementId)?.let(RecordedTarget::from) ?: return Refusal("The tapped element is gone.")
                when (val m = ElementMatcher.match(target, now)) {
                    is ElementMatcher.Result.Hit -> PhoneAction.Tap(m.element.id, m.element.centerX, m.element.centerY, action.reason)
                    else -> return Refusal(m.stopReason() ?: "The tapped element is gone.")
                }
            }
            else -> action
        }
        HandBackDetector.inspectAction(moved, now)?.let { return Refusal(it.reason) }
        return Ready(moved)
    }

    /**
     * Reads the screen, giving DroidCommand's own windows (such as the approval card that was just answered) up to
     * [settleMs] to close first. DroidCommand's own screens hold keys, settings and the approval cards themselves.
     */
    private fun captureAwayFromOwnApp(): CaptureResult {
        val deadline = nowMs() + settleMs
        while (true) {
            val c = access.capture()
            if (c !is CaptureResult.Ok || !ExcludedPackages.isOwnApp(c.observation.packageName) || nowMs() >= deadline) return c
            sleep(SETTLE_POLL_MS)
        }
    }

    private fun liveSession(): Session? {
        val s = session ?: return null
        if (nowMs() - s.lastCallMs > sessionIdleMs) {
            session = null
            return null
        }
        return s
    }

    private fun openSession(client: String): Session? {
        session = null
        return when (approver.approveSession(client, approvalTimeoutMs)) {
            OwnerAnswer.ALLOWED -> Session("agent-${nowMs()}", client, nowMs()).also { session = it }
            OwnerAnswer.DENIED, OwnerAnswer.TIMED_OUT -> null
        }
    }

    private fun log(s: Session, proposed: String, approval: String, result: String) {
        stepLog?.append(SupervisedReceipt(s.id, s.steps + 1, "[${s.client}] $proposed", approval, result, "", "", nowMs()))
    }

    private fun AfterObservation.describe(): String = when (this) {
        is AfterObservation.Stopped -> reason
        is AfterObservation.Denied -> reason
        is AfterObservation.LimitReached -> reason
        is AfterObservation.HandBack -> reason
        is AfterObservation.AskModel -> "ready"
        is AfterObservation.AwaitingApproval -> pending.action.summary()
    }

    private fun AfterPlan.describe(): String = when (this) {
        is AfterPlan.Stopped -> reason
        is AfterPlan.Denied -> reason
        is AfterPlan.LimitReached -> reason
        is AfterPlan.Invalid -> reason
        is AfterPlan.HandBack -> reason
        is AfterPlan.Finished -> reason
        is AfterPlan.AwaitingApproval -> pending.action.summary()
        is AfterPlan.AutoRun -> pending.action.summary()
    }

    private inline fun <T> ReentrantLock.withTryLock(block: () -> T): T? {
        if (!tryLock()) return null
        return try {
            block()
        } finally {
            unlock()
        }
    }

    companion object {
        const val SESSION_IDLE_MS = 10 * 60_000L
        const val SETTLE_MS = 4_000L
        const val SETTLE_POLL_MS = 250L
        const val OFF_MESSAGE =
            "Phone control for coding agents is off. The owner turns it on in DroidCommand AI under Advanced → Built-in features."

        /** The client's self-reported name, shown to the owner. Untrusted: kept short and printable. */
        fun cleanClient(raw: String): String =
            raw.filter { it.isLetterOrDigit() || it in " ._-" }.trim().take(40).ifBlank { "A coding agent" }
    }
}

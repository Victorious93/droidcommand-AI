package ai.droidcommand.screen.agentbridge

import ai.droidcommand.screen.supervised.AfterObservation
import ai.droidcommand.screen.supervised.AfterPlan
import ai.droidcommand.screen.supervised.ApproveDecision
import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.ExcludedPackages
import ai.droidcommand.screen.supervised.HandBackDetector
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.PhoneStepExecutor
import ai.droidcommand.screen.supervised.ScreenKey
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.SecretRedaction
import ai.droidcommand.screen.supervised.SupervisedLimits
import ai.droidcommand.screen.supervised.SupervisedReceipt
import ai.droidcommand.screen.supervised.SupervisedRun
import ai.droidcommand.screen.supervised.SupervisedStepLog
import java.util.concurrent.atomic.AtomicLong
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
 * How one bridge differs from another. The defaults are the coding-agent bridge, where the owner taps Allow on every
 * session and step. Dock mode changes them (see [DockTapRules] and [DockController]).
 */
data class BridgeMode(
    /** Written to the step log in the approval column for a step that was allowed to run. */
    val approvalLabel: String = "allowed",
    /** Told to the agent with every screen read. */
    val stepNote: String = "Each step needs the owner's Allow on the phone.",
    val offMessage: () -> String = { PhoneAgentBridge.OFF_MESSAGE },
    /** Extra reason to hand a planned step back to the owner, on top of [HandBackDetector]. */
    val refuseStep: (PhoneAction, ScreenObservation) -> String? = { _, _ -> null },
    val onScreenShared: () -> Unit = {},
    val onHandBack: () -> Unit = {},
    /** Press Home when DroidCommand itself is in front, instead of only refusing. */
    val leaveOwnApp: Boolean = false,
)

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
    private val executor: PhoneStepExecutor = PhoneStepExecutor(access, nowMs, sleep),
    private val stopped: () -> Boolean = { false },
    private val onSessionOpened: () -> Unit = {},
    private val mode: BridgeMode = BridgeMode(),
) {
    private val lock = ReentrantLock()
    private val generation = AtomicLong()
    private var session: Session? = null

    private class Session(val generation: Long, val id: String, val client: String, var lastCallMs: Long) {
        var steps = 0
        var lastObservation: ScreenObservation? = null
        var observedAtMs = 0L

        /*
         * Stall guard. Each step gets its own SupervisedRun, so the run's own counters never see a second step.
         * lastRanScreen: the screen the last executed step ran on.
         * unchangedStreak: steps in a row whose next reading showed the same screen.
         * unchangedComparedAt: the steps value unchangedStreak was last updated for, so a retried proposal is not
         * counted twice.
         */
        var lastRanScreen: ScreenKey? = null
        var unchangedStreak = 0
        var unchangedComparedAt = 0
    }

    fun readScreen(client: String): BridgeReply = guarded { readLocked(cleanClient(client)) }

    /** [fields] are the tool arguments as text: action, reason, and element / text / direction / package. */
    fun act(client: String, fields: Map<String, String>): BridgeReply = guarded { actLocked(cleanClient(client), fields) }

    fun revoke() {
        generation.incrementAndGet()
    }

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
            if (stopped() && session != null) {
                session = null
                BridgeReply(STOPPED_MESSAGE, refused = true)
            } else if (!enabled()) {
                session = null
                BridgeReply(mode.offMessage(), refused = true)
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
        if (!enabled() || s.generation != generation.get()) return BridgeReply(mode.offMessage(), refused = true)
        s.lastObservation = null
        s.lastCallMs = nowMs()
        var first = captureAwayFromOwnApp()
        if (mode.leaveOwnApp && first is CaptureResult.Ok && ExcludedPackages.isOwnApp(first.observation.packageName)) {
            // The owner left DroidCommand in front (for example right after turning dock mode on). Home is harmless.
            access.perform(PhoneAction.Home("Leave DroidCommand"), SupervisedLimits.EXECUTE_TIMEOUT_MS)
            sleep(SETTLE_POLL_MS)
            first = captureAwayFromOwnApp()
        }
        val observation = when (val c = first) {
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
            mode.onHandBack()
            return BridgeReply("${finding.reason} The screen is not shown to you. Tell the owner this step is theirs.", refused = true)
        }
        if (!enabled() || s.generation != generation.get()) return BridgeReply(mode.offMessage(), refused = true)
        s.lastObservation = observation
        s.observedAtMs = nowMs()
        mode.onScreenShared()
        return BridgeReply(
            buildString {
                appendLine("Steps used: ${s.steps} of ${SupervisedLimits.MAX_STEPS}. ${mode.stepNote}")
                append(SecretRedaction.protectPrompt(observation.labelledForModel()))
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
            is AfterObservation.HandBack -> {
                mode.onHandBack()
                return BridgeReply("${seen.reason} Tell the owner this step is theirs.", refused = true)
            }
            else -> return BridgeReply("The step could not start: ${seen.describe()}", refused = true)
        }
        val pending = when (val plan = gate.ingestModelFields(fields, observed)) {
            is AfterPlan.AwaitingApproval -> plan.pending
            is AfterPlan.Finished -> {
                session = null
                return BridgeReply("Finished: ${plan.reason}. The session is closed.")
            }
            is AfterPlan.HandBack -> {
                log(s, "hand_back", "hand_back", "not run")
                mode.onHandBack()
                return BridgeReply("${plan.reason} Tell the owner this step is theirs.", refused = true)
            }
            is AfterPlan.Invalid -> return BridgeReply("That step is not valid: ${plan.reason}", refused = true)
            else -> return BridgeReply("The step could not be planned: ${plan.describe()}", refused = true)
        }

        mode.refuseStep(pending.action, observed)?.let { reason ->
            gate.stop(reason)
            log(s, pending.action.auditSummary(), "hand_back", "not run")
            mode.onHandBack()
            return BridgeReply("$reason Tell the owner this step is theirs.", refused = true)
        }

        // Three steps in a row each left the screen as it was: nothing is working. Hand back before the owner is asked
        // again; the session ends, so the next read asks the owner to allow a new one.
        if (noteUnchanged(s, ScreenKey.of(observed)) >= MAX_UNCHANGED_STEPS) {
            gate.stop("Three steps did not change the screen")
            log(s, pending.action.auditSummary(), "hand_back", "not run")
            session = null
            mode.onHandBack()
            return BridgeReply(
                "Three steps in a row did not change the screen. Check the app and do this step yourself. The session ended; nothing more was done.",
                refused = true,
            )
        }
        if (stopped()) {
            gate.stop("Owner stopped")
            session = null
            return BridgeReply(STOPPED_MESSAGE, refused = true)
        }
        when (approver.approveStep(client, pending, approvalTimeoutMs)) {
            OwnerAnswer.DENIED -> {
                gate.stop("Owner denied")
                log(s, pending.action.auditSummary(), "denied", "not run")
                session = null // a Deny ends the session; the next read asks the owner again
                return BridgeReply("The owner tapped Deny. Nothing was done and the session ended. Ask them what they want first.", refused = true)
            }
            OwnerAnswer.TIMED_OUT -> {
                gate.stop("Owner did not answer")
                log(s, pending.action.auditSummary(), "timed_out", "not run")
                return BridgeReply("The owner did not answer in time. Nothing was done.", refused = true)
            }
            OwnerAnswer.ALLOWED -> Unit
        }
        if (stopped()) {
            gate.stop("Owner stopped")
            session = null
            return BridgeReply(STOPPED_MESSAGE, refused = true)
        }
        when (val ok = gate.approve(pending.id)) {
            is ApproveDecision.Run -> Unit
            is ApproveDecision.Denied -> {
                log(s, pending.action.auditSummary(), mode.approvalLabel, "not run: ${ok.reason}")
                return BridgeReply("Allowed, but not run: ${ok.reason}", refused = true)
            }
        }
        val action = pending.action
        val result = executor.execute(pending, settleMs = settleMs) {
            !stopped() && enabled() && s.generation == generation.get() && liveSession() === s
        }
        s.steps += 1
        return when (result) {
            is PerformResult.Ok -> {
                s.lastRanScreen = ScreenKey.of(observed)
                gate.executed(true, result.detail)
                log(s, action.auditSummary(), mode.approvalLabel, "ok: ${result.detail}")
                BridgeReply("Done: ${action.auditSummary()} (${result.detail}). Read the screen again before the next step.")
            }
            is PerformResult.Failed -> {
                gate.executed(false, result.reason)
                log(s, action.auditSummary(), mode.approvalLabel, "failed: ${result.reason}")
                BridgeReply("The step failed: ${result.reason}", refused = true)
            }
        }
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

    /**
     * Updates and returns the count of steps in a row that left the screen unchanged: compares the reading [now] with the
     * screen the last executed step ran on, once per executed step. A changed screen, or no step yet, resets it to zero.
     */
    private fun noteUnchanged(s: Session, now: ScreenKey): Int {
        if (s.unchangedComparedAt != s.steps) {
            s.unchangedComparedAt = s.steps
            s.unchangedStreak = if (s.lastRanScreen == now) s.unchangedStreak + 1 else 0
        }
        return s.unchangedStreak
    }

    private fun liveSession(): Session? {
        val s = session ?: return null
        if (s.generation != generation.get() || nowMs() - s.lastCallMs > sessionIdleMs) {
            session = null
            return null
        }
        return s
    }

    private fun openSession(client: String): Session? {
        val epoch = generation.get()
        session = null
        return when (approver.approveSession(client, approvalTimeoutMs)) {
            OwnerAnswer.ALLOWED -> Session(epoch, "agent-${nowMs()}", client, nowMs()).also {
                session = it
                onSessionOpened()
            }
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
        is AfterObservation.AwaitingApproval -> pending.action.auditSummary()
    }

    private fun AfterPlan.describe(): String = when (this) {
        is AfterPlan.Stopped -> reason
        is AfterPlan.Denied -> reason
        is AfterPlan.LimitReached -> reason
        is AfterPlan.Invalid -> reason
        is AfterPlan.HandBack -> reason
        is AfterPlan.Finished -> reason
        is AfterPlan.AwaitingApproval -> pending.action.auditSummary()
        is AfterPlan.AutoRun -> pending.action.auditSummary()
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

        /** Executed steps in a row that may leave the screen unchanged before the next one is handed back. */
        const val MAX_UNCHANGED_STEPS = 3
        const val SETTLE_MS = 4_000L
        const val SETTLE_POLL_MS = 250L
        const val OFF_MESSAGE =
            "Phone control for coding agents is off. The owner turns it on in DroidCommand AI under Advanced → Built-in features."
        const val STOPPED_MESSAGE =
            "The owner stopped this run. Nothing further was done. Outstanding remote work stays listed until they acknowledge it."

        /** The client's self-reported name, shown to the owner. Untrusted: kept short and printable. */
        fun cleanClient(raw: String): String =
            raw.filter { it.isLetterOrDigit() || it in " ._-" }.trim().take(40).ifBlank { "A coding agent" }
    }
}

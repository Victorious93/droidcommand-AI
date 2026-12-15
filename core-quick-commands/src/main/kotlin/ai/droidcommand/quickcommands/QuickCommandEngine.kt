package ai.droidcommand.quickcommands

import java.util.UUID

sealed class QuickInterpret {
    data class Disabled(val reason: String = "Quick offline commands are off. Turn them on under Advanced → Built-in features.") : QuickInterpret()
    data class NoMatch(val reason: String = "That is not a supported quick command. Try flashlight, volume, battery, camera, clock, calculator, an alarm, or Do Not Disturb.") : QuickInterpret()
    data class Matched(val match: QuickMatch) : QuickInterpret()
}

sealed class QuickDecision {
    data class NeedsConfirm(val match: QuickMatch, val showSkipOption: Boolean) : QuickDecision()
    data class ReadyToRun(val match: QuickMatch, val skippedConfirm: Boolean) : QuickDecision()
    data class Denied(val match: QuickMatch) : QuickDecision()
}

data class QuickRunResult(
    val ok: Boolean,
    val message: String,
)

fun interface QuickActionRunner {
    fun run(match: QuickMatch): QuickRunResult
}

data class QuickCommandReceipt(
    val id: String,
    val actionId: String,
    val phrase: String,
    val source: String,
    val confirmed: Boolean,
    val skippedConfirm: Boolean,
    val outcome: String,
    val detail: String,
    val atMs: Long,
)

interface QuickCommandReceiptStore {
    fun add(receipt: QuickCommandReceipt)
    fun all(): List<QuickCommandReceipt>
}

class InMemoryQuickCommandReceiptStore(private val capacity: Int = 500) : QuickCommandReceiptStore {
    private val items = mutableListOf<QuickCommandReceipt>()

    @Synchronized
    override fun add(receipt: QuickCommandReceipt) {
        if (items.size >= capacity) items.removeAt(0)
        items += receipt
    }

    @Synchronized
    override fun all(): List<QuickCommandReceipt> = items.toList()
}

fun interface QuickCommandAudit {
    /** Return false if the trail is full and the action must not run unaudited. */
    fun record(kind: String, subject: String, detail: String): Boolean
}

/**
 * Match → confirm → run. Nothing runs until [decide] returns [QuickDecision.ReadyToRun]
 * except when the owner already chose "don't ask again" for that harmless action.
 */
class QuickCommandEngine(
    private val skipStore: QuickSkipStore,
    private val receipts: QuickCommandReceiptStore,
    private val audit: QuickCommandAudit,
    private val runner: QuickActionRunner,
    private val enabled: () -> Boolean,
    private val localAsk: QuickCommandLocalAsk = UnavailableLocalAsk,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun interpret(phrase: String): QuickInterpret {
        if (!enabled()) return QuickInterpret.Disabled()
        val trimmed = phrase.trim()
        if (trimmed.isBlank()) return QuickInterpret.NoMatch("Type a short command, such as turn on the flashlight.")
        if (QuickPhraseMatcher.refuses(trimmed)) return QuickInterpret.NoMatch()
        QuickPhraseMatcher.match(trimmed)?.let { return QuickInterpret.Matched(it) }
        if (localAsk.available()) {
            val text = runCatching { localAsk.ask(LocalFunctionCallParser.systemPrompt(), trimmed) }.getOrNull()
            LocalFunctionCallParser.parse(text, trimmed)?.let { return QuickInterpret.Matched(it) }
        }
        return QuickInterpret.NoMatch()
    }

    fun decide(match: QuickMatch): QuickDecision {
        if (skipStore.skips(match.action.id) && match.action.allowsSkip) {
            return QuickDecision.ReadyToRun(match, skippedConfirm = true)
        }
        return QuickDecision.NeedsConfirm(match, showSkipOption = match.action.allowsSkip)
    }

    fun approve(match: QuickMatch, skipThisHarmless: Boolean): QuickDecision {
        if (skipThisHarmless) skipStore.remember(match.action.id)
        return QuickDecision.ReadyToRun(match, skippedConfirm = false)
    }

    fun deny(match: QuickMatch): QuickDecision {
        record(match, confirmed = false, skipped = false, outcome = "denied", detail = "Owner tapped Don't", okToRun = false)
        return QuickDecision.Denied(match)
    }

    fun run(decision: QuickDecision.ReadyToRun): QuickRunResult {
        val match = decision.match
        if (!audit.record("APPROVAL_APPROVED", subject(match), "running ${match.action.id}")) {
            val failed = QuickRunResult(false, "The activity log is full, so this command did not run.")
            receipts.add(receipt(match, confirmed = !decision.skippedConfirm, skipped = decision.skippedConfirm, outcome = "failed", detail = failed.message))
            return failed
        }
        val result = runner.run(match)
        record(match, confirmed = !decision.skippedConfirm, skipped = decision.skippedConfirm, outcome = if (result.ok) "ran" else "failed", detail = result.message, okToRun = result.ok)
        return result
    }

    fun submit(phrase: String): Pair<QuickInterpret, QuickDecision?> {
        val interpreted = interpret(phrase)
        val matched = interpreted as? QuickInterpret.Matched ?: return interpreted to null
        return interpreted to decide(matched.match)
    }

    private fun record(match: QuickMatch, confirmed: Boolean, skipped: Boolean, outcome: String, detail: String, okToRun: Boolean) {
        val kind = when (outcome) {
            "denied" -> "APPROVAL_DENIED"
            "ran" -> "ACCESS_GRANTED"
            else -> "ACCESS_DENIED"
        }
        if (okToRun || outcome != "ran") audit.record(kind, subject(match), detail)
        receipts.add(receipt(match, confirmed, skipped, outcome, detail))
    }

    private fun receipt(match: QuickMatch, confirmed: Boolean, skipped: Boolean, outcome: String, detail: String) =
        QuickCommandReceipt(
            id = UUID.randomUUID().toString(),
            actionId = match.action.id,
            phrase = match.phrase.take(200),
            source = match.source.name.lowercase(),
            confirmed = confirmed,
            skippedConfirm = skipped,
            outcome = outcome,
            detail = detail.take(500),
            atMs = clock(),
        )

    private fun subject(match: QuickMatch) = "quick_offline_command:${match.action.id}"
}

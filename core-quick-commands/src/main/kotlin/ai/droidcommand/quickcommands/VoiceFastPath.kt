package ai.droidcommand.quickcommands

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the hands-free assistant should do with one sentence before (or instead of) asking the AI. */
sealed class FastPathRoute {
    /** Answer on the phone, no AI: the time or the date. */
    data class Answer(val text: String) : FastPathRoute()

    /** The owner already chose "don't ask again" for this harmless command: run it now. */
    data class RunNow(val decision: QuickDecision.ReadyToRun) : FastPathRoute()

    /** Show the usual quick-command card. The owner still taps Do it. */
    data class Confirm(val match: QuickMatch, val spoken: String) : FastPathRoute()

    /** Not a fast-path sentence: send it to the AI as before. */
    data object NotFast : FastPathRoute()
}

/**
 * Voice fast path ("Jarvis mode"): simple spoken commands handled on the phone
 * with no AI round trip. Rules only. The local model is never asked, so this
 * stays fast and cannot invent an action. Quick commands keep their own rules:
 * an action runs without a tap only when the owner already ticked "don't ask
 * again" for that harmless action. Anything with a forbidden word (messages,
 * calls, pay, Wi-Fi, delete…) is never fast-pathed.
 */
object VoiceFastPath {
    private val timeQuestions = setOf(
        "what time is it", "whats the time", "what is the time", "time", "tell me the time",
        "what time is it now", "current time",
    )
    private val dateQuestions = setOf(
        "whats the date", "what is the date", "whats todays date", "what is todays date", "date",
        "what day is it", "what day is today", "what is today", "whats today", "todays date",
    )

    /**
     * [quickEnabled] is the Quick offline commands switch. Time and date answers
     * work without it; phone actions need it.
     */
    fun route(
        spoken: String,
        quickEnabled: Boolean,
        decide: (QuickMatch) -> QuickDecision,
        now: () -> ZonedDateTime = ZonedDateTime::now,
        locale: Locale = Locale.getDefault(),
    ): FastPathRoute {
        val trimmed = spoken.trim()
        if (trimmed.isBlank() || trimmed.length > 200) return FastPathRoute.NotFast
        if (QuickPhraseMatcher.refuses(trimmed)) return FastPathRoute.NotFast
        val compact = QuickPhraseMatcher.stripFillers(QuickPhraseMatcher.normalize(trimmed))
        if (compact in timeQuestions) {
            return FastPathRoute.Answer("It's ${now().format(DateTimeFormatter.ofPattern("h:mm a", locale))}.")
        }
        if (compact in dateQuestions) {
            return FastPathRoute.Answer("It's ${now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale))}.")
        }
        if (!quickEnabled) return FastPathRoute.NotFast
        val match = QuickPhraseMatcher.match(trimmed) ?: return FastPathRoute.NotFast
        return when (val decision = decide(match)) {
            is QuickDecision.ReadyToRun -> FastPathRoute.RunNow(decision)
            is QuickDecision.NeedsConfirm -> FastPathRoute.Confirm(
                decision.match,
                spoken = "${decision.match.confirmText().removeSuffix(".")}? Tap Do it.",
            )
            is QuickDecision.Denied -> FastPathRoute.NotFast
        }
    }
}

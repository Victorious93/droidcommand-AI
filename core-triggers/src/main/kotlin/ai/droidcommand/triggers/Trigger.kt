package ai.droidcommand.triggers

/**
 * One owner-made "when this happens, do that" rule.
 *
 * Idea only from Panda / Tasker-style event automations: no source copied.
 * A firing never sends messages, never calls, never pays, and never starts a
 * phone-control run on its own. The only thing that can run without a tap is a
 * HARMLESS quick offline command the owner ticked "run without asking" for.
 */
data class TriggerRule(
    val id: String,
    val name: String,
    val condition: TriggerCondition,
    val action: TriggerAction,
    val paused: Boolean = false,
    val createdAtMillis: Long,
)

sealed class TriggerCondition {
    /**
     * A notification posted by [packageName]. When [contains] is not blank it must
     * appear (case-insensitive) in the title or text. Texts are covered by picking
     * the SMS app's package. Ongoing notifications (music, downloads) never match.
     */
    data class NotificationFrom(val packageName: String, val contains: String = "") : TriggerCondition()

    /** The charger was plugged in ([connected] true) or unplugged. */
    data class PowerChange(val connected: Boolean) : TriggerCondition()
}

sealed class TriggerAction {
    /**
     * One action from the quick offline command allow-list. [runWithoutAsking]
     * only has effect for HARMLESS actions; anything else is always offered as a
     * notification the owner must tap.
     */
    data class QuickCommand(val actionId: String, val runWithoutAsking: Boolean = false) : TriggerAction()

    /** Read the matching notification's title and text aloud. */
    data object SpeakNotification : TriggerAction()

    /** Post a notification; tapping it opens Phone control with [goal] filled in. The owner taps Start. */
    data class OfferPhoneTask(val goal: String) : TriggerAction()
}

/** Something the phone saw. Built by the app's listener and receiver. */
sealed class TriggerEvent {
    abstract val atMillis: Long

    data class NotificationPosted(
        val packageName: String,
        val title: String,
        val text: String,
        val ongoing: Boolean,
        override val atMillis: Long,
    ) : TriggerEvent()

    data class Power(val connected: Boolean, override val atMillis: Long) : TriggerEvent()
}

/** What the app should do for one firing. */
sealed class TriggerOutcome {
    abstract val rule: TriggerRule

    /** Run this harmless quick command now, no tap. */
    data class RunQuick(override val rule: TriggerRule, val actionId: String) : TriggerOutcome()

    /** Post a notification with a "Do it" button for this quick command. */
    data class OfferQuick(override val rule: TriggerRule, val actionId: String) : TriggerOutcome()

    /** Speak [text] with text-to-speech. */
    data class Speak(override val rule: TriggerRule, val text: String) : TriggerOutcome()

    /** Post a notification that opens Phone control with [goal] filled in. */
    data class OfferPhoneTask(override val rule: TriggerRule, val goal: String) : TriggerOutcome()
}

/** Privacy-light record of one firing or skip. Never stores the notification text. */
data class TriggerFiring(
    val ruleId: String,
    val ruleName: String,
    val atMillis: Long,
    val outcome: String,
    val detail: String,
)

object TriggerLimits {
    const val MAX_RULES = 20
    const val MAX_NAME_CHARS = 60
    const val MAX_CONTAINS_CHARS = 80
    const val MAX_GOAL_CHARS = 300
    const val MAX_SPOKEN_CHARS = 300
    const val MAX_HISTORY = 100

    /** A rule cannot fire again within this many milliseconds. */
    const val COOLDOWN_MS = 60_000L

    /** Per rule, per rolling 24 hours. */
    const val MAX_FIRINGS_PER_RULE_PER_DAY = 20

    /** All rules together, per rolling hour. Stops notification storms. */
    const val MAX_FIRINGS_PER_HOUR = 30

    /** One event can fire at most this many rules. */
    const val MAX_RULES_PER_EVENT = 3

    const val ID_LENGTH = 12
    val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,32}")
    val PACKAGE_PATTERN = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
}

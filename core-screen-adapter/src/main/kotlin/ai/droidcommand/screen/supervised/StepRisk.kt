package ai.droidcommand.screen.supervised

/**
 * Trusted autonomy (risk-graded steps) for supervised phone control.
 *
 * With the owner's "Trusted autonomy" switch on, a step that this classifier grades [StepRisk.LOW] may run
 * without an approval card. Everything else still waits for the owner's tap, exactly as before.
 *
 * This only ever relaxes the *card*, never a refusal: [HandBackDetector] runs first on every observation and
 * every action (login, password, 2FA, captcha, payment, permission dialogs, system settings, this app's own
 * screen, excluded packages and the [BlockedButtons] list all hand control back before this is consulted).
 *
 * Graded LOW (may auto-run):
 *  - Scroll, Back and Home: they navigate and change no data.
 *  - OpenApp: launching an app changes no data (excluded packages are already refused by [HandBackDetector]).
 *  - Tap on a clickable, labelled element whose label contains none of [RISKY_WORDS].
 *  - Type, only into a screen that shows a search field, and only text with no line break.
 *
 * Graded NEEDS_APPROVAL: unlabelled taps, taps whose label suggests sending, posting, saving, calling,
 * joining, signing in or out, removing or changing data, and every other Type.
 *
 * Inspired by FoneClaw's and Handy AI's risk-graded approvals (product descriptions only; no source read or
 * copied).
 */
enum class StepRisk { LOW, NEEDS_APPROVAL }

data class StepGrade(val risk: StepRisk, val reason: String)

object StepRiskClassifier {
    /** Most auto-run steps in a row before the owner must tap once (resets on any owner-approved step). */
    const val MAX_AUTO_STEPS_IN_A_ROW = 8

    /**
     * Label words that make a tap need the owner. Matched as whole words on the normalized label, on top of
     * [BlockedButtons] (which hands back instead).
     */
    val RISKY_WORDS: Set<String> = setOf(
        "accept", "add", "agree", "allow", "apply", "archive", "block", "book", "call", "cancel", "checkout",
        "clear", "confirm", "connect", "continue", "create", "decline", "dial", "disable", "disconnect",
        "discard", "edit", "enable", "erase", "follow", "forward", "grant", "invite", "join", "leave", "like",
        "log", "login", "logout", "mute", "order", "pair", "post", "publish", "record", "remove", "rename",
        "report", "request", "reserve", "reset", "reply", "restore", "save", "share", "sign", "signin",
        "signout", "submit", "subscribe", "switch", "transfer", "turn", "unfollow", "unsubscribe", "update",
        "upload", "vote", "wipe",
    )

    private val SEARCH_HINT = Regex("\\bsearch\\b|search_|_search|searchbox|search_src_text|\\bfind\\b", RegexOption.IGNORE_CASE)

    fun grade(action: PhoneAction, observation: ScreenObservation): StepGrade = when (action) {
        is PhoneAction.Scroll -> low("Scrolling changes no data.")
        is PhoneAction.Back -> low("Back changes no data.")
        is PhoneAction.Home -> low("Home changes no data.")
        is PhoneAction.OpenApp -> low("Opening an app changes no data.")
        is PhoneAction.Tap -> gradeTap(action, observation)
        is PhoneAction.Type -> gradeType(action, observation)
        is PhoneAction.Done, is PhoneAction.HandBack -> ask("Not a runnable step.")
    }

    private fun gradeTap(action: PhoneAction.Tap, observation: ScreenObservation): StepGrade {
        val el = observation.element(action.elementId) ?: return ask("The tap does not match a labelled element.")
        if (!el.clickable) return ask("The element is not marked as tappable.")
        val label = BlockedButtons.normalize(el.text.ifBlank { el.contentDescription })
        if (label.isEmpty()) return ask("The element has no visible label.")
        val words = label.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
        val risky = words.firstOrNull { it in RISKY_WORDS }
        if (risky != null) return ask("The label '$label' contains '$risky'.")
        return low("A plainly labelled tap ('$label').")
    }

    private fun gradeType(action: PhoneAction.Type, observation: ScreenObservation): StepGrade {
        if (action.text.contains('\n') || action.text.contains('\r')) return ask("The text has a line break.")
        val hasSearchField = observation.elements.any { el ->
            el.className.endsWith("EditText") &&
                (SEARCH_HINT.containsMatchIn(el.resourceId) || SEARCH_HINT.containsMatchIn(el.text) || SEARCH_HINT.containsMatchIn(el.contentDescription))
        }
        return if (hasSearchField) low("Typing into a search field.") else ask("Typing outside a search field.")
    }

    private fun low(reason: String) = StepGrade(StepRisk.LOW, reason)
    private fun ask(reason: String) = StepGrade(StepRisk.NEEDS_APPROVAL, reason)
}

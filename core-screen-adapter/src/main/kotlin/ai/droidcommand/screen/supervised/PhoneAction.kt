package ai.droidcommand.screen.supervised

/**
 * One owner-approved step. The model may propose only one of these at a time.
 * Coordinates come from a labelled UI dump, never from a free-form guess the
 * executor blindly trusts without a matching labelled element (except BACK/HOME).
 */
sealed class PhoneAction {
    abstract val reason: String

    data class Tap(val elementId: Int, val x: Int, val y: Int, override val reason: String, val longPress: Boolean = false) : PhoneAction()
    data class Type(val text: String, override val reason: String) : PhoneAction()
    data class Scroll(val direction: ScrollDirection, override val reason: String) : PhoneAction()
    data class Swipe(val direction: ScrollDirection, val percent: Int, override val reason: String) : PhoneAction() {
        init {
            require(percent in 10..70)
        }

        fun path(width: Int, height: Int): IntArray {
            require(width > 0 && height > 0)
            val x = width / 2
            val y = height / 2
            val dx = width * percent / 200
            val dy = height * percent / 200
            return when (direction) {
                ScrollDirection.UP -> intArrayOf(x, y + dy, x, y - dy)
                ScrollDirection.DOWN -> intArrayOf(x, y - dy, x, y + dy)
                ScrollDirection.LEFT -> intArrayOf(x + dx, y, x - dx, y)
                ScrollDirection.RIGHT -> intArrayOf(x - dx, y, x + dx, y)
            }
        }
    }

    data class WaitForElement(val label: String, override val reason: String) : PhoneAction() {
        companion object {
            fun valid(label: String): Boolean = label.isNotBlank() && label.length <= 80 &&
                label.none { it.isISOControl() } && !SecretRedaction.mustOmitText(label)
        }
    }

    data class Back(override val reason: String) : PhoneAction()
    data class Home(override val reason: String) : PhoneAction()
    data class OpenApp(val packageName: String, override val reason: String) : PhoneAction()
    data class Done(override val reason: String) : PhoneAction()
    data class HandBack(override val reason: String) : PhoneAction()

    fun auditSummary(): String = summary().substringBefore(": ")

    fun summary(): String = when (this) {
        is Tap -> "${if (longPress) "Long-press" else "Tap"} #$elementId at ($x,$y): $reason"
        is Swipe -> "Swipe ${direction.name.lowercase()} $percent%: $reason"
        is WaitForElement -> "Wait for element: $reason"
        is Type -> "Type ${text.length} characters: $reason"
        is Scroll -> "Scroll ${direction.name.lowercase()}: $reason"
        is Back -> "Back: $reason"
        is Home -> "Home: $reason"
        is OpenApp -> "Open $packageName: $reason"
        is Done -> "Done: $reason"
        is HandBack -> "Hand back: $reason"
    }
}

enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

sealed class PlanResult {
    data class Ok(val action: PhoneAction) : PlanResult()
    data class Invalid(val reason: String) : PlanResult()
}

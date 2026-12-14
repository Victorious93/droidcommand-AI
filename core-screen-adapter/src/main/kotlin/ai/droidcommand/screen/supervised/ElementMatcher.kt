package ai.droidcommand.screen.supervised

/**
 * Finds a recorded tap target on a fresh screen dump. Identity fields
 * (label / resource-id / text / content-description) must match. Bounds are
 * only a tie-breaker when more than one element already matches those fields.
 * Coordinates alone are never enough.
 */
object ElementMatcher {
    sealed class Result {
        data class Hit(val element: LabeledElement) : Result()
        data class Miss(val reason: String) : Result()
        data class Ambiguous(val reason: String) : Result()

        fun stopReason(): String? = when (this) {
            is Hit -> null
            is Miss -> reason
            is Ambiguous -> reason
        }
    }

    fun match(target: RecordedTarget?, observation: ScreenObservation): Result {
        if (target == null || !target.hasIdentity()) {
            return Result.Miss(
                "This tap has no label, resource-id, or text, so it cannot be replayed. " +
                    "Taps never use raw coordinates.",
            )
        }
        val candidates = observation.elements.filter { matchesIdentity(target, it) }
        if (candidates.isEmpty()) {
            return Result.Miss("The target “${target.describe()}” is not on this screen. Nothing was tapped.")
        }
        if (candidates.size == 1) return Result.Hit(candidates.first())
        if (target.bounds.isNotBlank()) {
            val byBounds = candidates.filter { it.bounds == target.bounds }
            if (byBounds.size == 1) return Result.Hit(byBounds.first())
        }
        return Result.Ambiguous(
            "More than one “${target.describe()}” is on this screen, so nothing was tapped. Do this step yourself.",
        )
    }

    private fun matchesIdentity(target: RecordedTarget, element: LabeledElement): Boolean {
        if (target.resourceId.isNotBlank() && element.resourceId != target.resourceId) return false
        if (target.text.isNotBlank() && element.text != target.text) return false
        if (target.contentDescription.isNotBlank() && element.contentDescription != target.contentDescription) {
            return false
        }
        if (target.label.isNotBlank() && element.displayLabel() != target.label) return false
        return true
    }
}

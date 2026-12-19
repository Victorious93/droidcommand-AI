package ai.droidcommand.screen.supervised

enum class StepRisk { LOW, NEEDS_APPROVAL }

data class StepGrade(val risk: StepRisk, val reason: String)

/** A label, resource name or model explanation is never proof that a control is safe. */
object StepRiskClassifier {
    const val MAX_AUTO_STEPS_IN_A_ROW = 8

    fun grade(action: PhoneAction, observation: ScreenObservation): StepGrade {
        if (action !is PhoneAction.Scroll || action.direction !in setOf(ScrollDirection.DOWN, ScrollDirection.UP)) {
            return StepGrade(StepRisk.NEEDS_APPROVAL, "Only vertical scrolling can run automatically.")
        }
        val pkg = observation.packageName
        if (pkg.isBlank() || ExcludedPackages.isExcluded(pkg) || observation.truncated ||
            observation.elements.singleOrNull { it.scrollable }?.resourceId.isNullOrBlank() ||
            observation.elements.any { it.password || it.focused && it.editable || it.packageName != pkg }
        ) {
            return StepGrade(StepRisk.NEEDS_APPROVAL, "Cannot confirm a scrollable screen in one app.")
        }
        return StepGrade(StepRisk.LOW, "Vertical scroll in the current app.")
    }
}

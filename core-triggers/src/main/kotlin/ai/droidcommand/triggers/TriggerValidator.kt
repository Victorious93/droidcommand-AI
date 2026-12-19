package ai.droidcommand.triggers

import ai.droidcommand.quickcommands.ExcludedQuickLaunch
import ai.droidcommand.quickcommands.QuickActions
import java.security.SecureRandom

sealed class TriggerDraft {
    data class Ok(val rule: TriggerRule) : TriggerDraft()
    data class Invalid(val message: String) : TriggerDraft()
}

object TriggerValidator {
    /** This app. Its own notifications never fire a rule, so a rule cannot trigger itself. */
    const val OWN_PACKAGE = "ai.droidcommand.app"

    private val random = SecureRandom()
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    fun create(
        name: String,
        condition: TriggerCondition,
        action: TriggerAction,
        existingCount: Int,
        nowMillis: Long,
    ): TriggerDraft {
        if (existingCount >= TriggerLimits.MAX_RULES) {
            return TriggerDraft.Invalid("You can keep up to ${TriggerLimits.MAX_RULES} triggers. Delete one first.")
        }
        return validate(TriggerRule(newId(), name, condition, action, paused = false, createdAtMillis = nowMillis))
    }

    fun validate(rule: TriggerRule): TriggerDraft {
        if (!TriggerLimits.ID_PATTERN.matches(rule.id)) return TriggerDraft.Invalid("That trigger id is not valid.")
        val name = rule.name.trim().replace('\n', ' ')
        if (name.isBlank()) return TriggerDraft.Invalid("Give the trigger a name.")
        if (name.length > TriggerLimits.MAX_NAME_CHARS) {
            return TriggerDraft.Invalid("Keep the name under ${TriggerLimits.MAX_NAME_CHARS} characters.")
        }
        val condition = when (val c = rule.condition) {
            is TriggerCondition.NotificationFrom -> {
                val pkg = c.packageName.trim()
                if (!TriggerLimits.PACKAGE_PATTERN.matches(pkg)) {
                    return TriggerDraft.Invalid("Enter an app package name, such as com.google.android.apps.messaging.")
                }
                if (pkg.equals(OWN_PACKAGE, ignoreCase = true)) {
                    return TriggerDraft.Invalid("A trigger cannot watch this app's own notifications.")
                }
                if (ExcludedQuickLaunch.isExcludedPackage(pkg)) {
                    return TriggerDraft.Invalid("That app is excluded from DroidCommand-AI.")
                }
                val contains = c.contains.trim().replace('\n', ' ')
                if (contains.length > TriggerLimits.MAX_CONTAINS_CHARS) {
                    return TriggerDraft.Invalid("Keep the match text under ${TriggerLimits.MAX_CONTAINS_CHARS} characters.")
                }
                TriggerCondition.NotificationFrom(pkg, contains)
            }
            is TriggerCondition.PowerChange -> c
        }
        val action = when (val a = rule.action) {
            is TriggerAction.QuickCommand -> {
                val spec = QuickActions.byId[a.actionId]
                    ?: return TriggerDraft.Invalid("That is not a quick offline command.")
                // Only harmless, no-app-launch actions may run without a tap. Others are always offered.
                TriggerAction.QuickCommand(spec.id, runWithoutAsking = a.runWithoutAsking && canRunWithoutAsking(spec.id))
            }
            TriggerAction.SpeakNotification -> {
                if (condition !is TriggerCondition.NotificationFrom) {
                    return TriggerDraft.Invalid("Read aloud only works with a notification trigger.")
                }
                a
            }
            is TriggerAction.OfferPhoneTask -> {
                val goal = a.goal.trim()
                if (goal.isBlank()) return TriggerDraft.Invalid("Describe the phone task.")
                if (goal.length > TriggerLimits.MAX_GOAL_CHARS) {
                    return TriggerDraft.Invalid("Keep the task under ${TriggerLimits.MAX_GOAL_CHARS} characters.")
                }
                if (ExcludedQuickLaunch.namesPhrase(goal.lowercase())) {
                    return TriggerDraft.Invalid("That task names an app excluded from DroidCommand-AI.")
                }
                TriggerAction.OfferPhoneTask(goal)
            }
        }
        return TriggerDraft.Ok(rule.copy(name = name, condition = condition, action = action))
    }

    /**
     * Harmless quick commands that work while the app is in the background.
     * Opening an app is left out: Android blocks background activity starts, and
     * an app popping up on its own is surprising.
     */
    val RUN_WITHOUT_ASKING_IDS: Set<String> = setOf(
        QuickActions.FLASHLIGHT_ON.id,
        QuickActions.FLASHLIGHT_OFF.id,
        QuickActions.BATTERY_STATUS.id,
        QuickActions.VOLUME_UP.id,
        QuickActions.VOLUME_DOWN.id,
        QuickActions.VOLUME_MUTE.id,
    )

    fun canRunWithoutAsking(actionId: String): Boolean =
        actionId in RUN_WITHOUT_ASKING_IDS && QuickActions.byId[actionId]?.allowsSkip == true

    private fun newId(): String = buildString(TriggerLimits.ID_LENGTH) {
        repeat(TriggerLimits.ID_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }
}

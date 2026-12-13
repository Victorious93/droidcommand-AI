package ai.droidcommand.checkins

import kotlin.random.Random

sealed class CheckInDraft {
    data class Ok(val checkIn: CheckIn) : CheckInDraft()

    data class Invalid(val message: String) : CheckInDraft()
}

object CheckInValidator {
    fun create(
        prompt: String,
        schedule: CheckInSchedule,
        existingCount: Int,
        nowMillis: Long,
        id: String = newId(),
        paused: Boolean = false,
        createdAtMillis: Long? = null,
    ): CheckInDraft {
        if (existingCount >= CheckInLimits.MAX_CHECK_INS) {
            return CheckInDraft.Invalid("You can have at most ${CheckInLimits.MAX_CHECK_INS} check-ins.")
        }
        return validate(
            CheckIn(
                id = id,
                prompt = prompt,
                schedule = schedule,
                paused = paused,
                createdAtMillis = createdAtMillis ?: nowMillis,
            ),
        )
    }

    fun update(existing: CheckIn, prompt: String, schedule: CheckInSchedule, paused: Boolean): CheckInDraft =
        validate(existing.copy(prompt = prompt, schedule = schedule, paused = paused))

    fun validate(checkIn: CheckIn): CheckInDraft {
        if (!CheckInLimits.ID_PATTERN.matches(checkIn.id)) {
            return CheckInDraft.Invalid("That check-in id is not valid.")
        }
        val prompt = checkIn.prompt.trim()
        if (prompt.isEmpty()) return CheckInDraft.Invalid("Write a short prompt.")
        if (prompt.length > CheckInLimits.MAX_PROMPT_CHARS) {
            return CheckInDraft.Invalid("Keep the prompt under ${CheckInLimits.MAX_PROMPT_CHARS} characters.")
        }
        if (prompt.any { it.isISOControl() && it != '\n' }) {
            return CheckInDraft.Invalid("The prompt cannot include control characters.")
        }
        when (val schedule = checkIn.schedule) {
            is CheckInSchedule.DailyAt -> {
                if (schedule.hour !in 0..23 || schedule.minute !in 0..59) {
                    return CheckInDraft.Invalid("Pick a time between 00:00 and 23:59.")
                }
            }
            is CheckInSchedule.EveryHours -> {
                if (schedule.hours < CheckInLimits.MIN_INTERVAL_HOURS) {
                    return CheckInDraft.Invalid(
                        "The shortest repeat is every ${CheckInLimits.MIN_INTERVAL_HOURS} hour.",
                    )
                }
                if (schedule.hours > CheckInLimits.MAX_INTERVAL_HOURS) {
                    return CheckInDraft.Invalid("The longest repeat is every ${CheckInLimits.MAX_INTERVAL_HOURS} hours.")
                }
            }
        }
        return CheckInDraft.Ok(checkIn.copy(prompt = prompt))
    }

    fun newId(): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val chars = CharArray(CheckInLimits.ID_LENGTH) { alphabet[Random.nextInt(alphabet.length)] }
        return String(chars)
    }
}

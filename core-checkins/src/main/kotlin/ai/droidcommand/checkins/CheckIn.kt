package ai.droidcommand.checkins

/**
 * One notify-only scheduled check-in. Inspired by Kai's heartbeat/scheduled
 * tasks (https://github.com/SimonSchubert/Kai, Apache-2.0): ideas only; no
 * Kai source is copied. A firing never runs tools, never approves anything,
 * and never starts another check-in.
 */
data class CheckIn(
    val id: String,
    val prompt: String,
    val schedule: CheckInSchedule,
    val paused: Boolean = false,
    val createdAtMillis: Long,
)

sealed class CheckInSchedule {
    /** Once a day at [hour]:[minute] local time. WorkManager may delay this (Doze, battery). */
    data class DailyAt(val hour: Int, val minute: Int) : CheckInSchedule()

    /** Repeat every [hours] hours, at least [CheckInLimits.MIN_INTERVAL_HOURS]. */
    data class EveryHours(val hours: Int) : CheckInSchedule()
}

object CheckInLimits {
    const val MAX_CHECK_INS = 10
    const val MIN_INTERVAL_HOURS = 1
    const val MAX_INTERVAL_HOURS = 168
    const val MAX_PROMPT_CHARS = 400
    const val MAX_HISTORY = 100
    const val MAX_ATTEMPTS = 3
    const val ID_LENGTH = 12
    val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,32}")
}

data class CheckInNote(
    val id: String,
    val checkInId: String,
    val prompt: String,
    val atMillis: Long,
    val ok: Boolean,
    val text: String,
    val notice: String? = null,
)

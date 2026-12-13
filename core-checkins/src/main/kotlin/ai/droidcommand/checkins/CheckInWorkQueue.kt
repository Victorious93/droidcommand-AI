package ai.droidcommand.checkins

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * What to schedule. Timing is approximate: Android WorkManager may delay a run
 * (Doze, battery saver). No exact-alarm permission is required.
 */
data class CheckInWorkSpec(
    val uniqueName: String,
    val intervalHours: Long,
    val initialDelayMs: Long,
    val requiresBatteryNotLow: Boolean = true,
)

interface CheckInWorkQueue {
    fun upsert(spec: CheckInWorkSpec)

    fun cancel(uniqueName: String)

    fun cancelAll()

    fun scheduledNames(): Set<String>
}

class InMemoryCheckInWorkQueue : CheckInWorkQueue {
    private val lock = Any()
    private val items = linkedMapOf<String, CheckInWorkSpec>()

    override fun upsert(spec: CheckInWorkSpec) {
        synchronized(lock) { items[spec.uniqueName] = spec }
    }

    override fun cancel(uniqueName: String) {
        synchronized(lock) { items.remove(uniqueName) }
    }

    override fun cancelAll() {
        synchronized(lock) { items.clear() }
    }

    override fun scheduledNames(): Set<String> = synchronized(lock) { items.keys.toSet() }

    fun spec(uniqueName: String): CheckInWorkSpec? = synchronized(lock) { items[uniqueName] }
}

object CheckInWorkNames {
    private const val PREFIX = "checkin-"

    fun of(checkInId: String): String = PREFIX + checkInId

    fun idFrom(uniqueName: String): String = uniqueName.removePrefix(PREFIX)
}

object CheckInWorkPlanner {
    fun spec(checkIn: CheckIn, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): CheckInWorkSpec {
        val name = CheckInWorkNames.of(checkIn.id)
        return when (val schedule = checkIn.schedule) {
            is CheckInSchedule.EveryHours -> CheckInWorkSpec(
                uniqueName = name,
                intervalHours = schedule.hours.toLong(),
                initialDelayMs = 0L,
            )
            is CheckInSchedule.DailyAt -> CheckInWorkSpec(
                uniqueName = name,
                intervalHours = 24L,
                initialDelayMs = delayUntilDaily(nowMillis, schedule.hour, schedule.minute, zone),
            )
        }
    }

    fun delayUntilDaily(nowMillis: Long, hour: Int, minute: Int, zone: ZoneId): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli() - nowMillis
    }
}

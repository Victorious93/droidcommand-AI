package ai.droidcommand.fleet.messenger

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * DroidCommand's side of the Island inactivity wipe (Victorious, 24 Dec 2026): DroidCommand is the control panel,
 * VictorLaunch counts down and erases the Island work profile it owns. This builds the requests and reads the replies
 * of VictorLaunch's `island.wipe_timer.get` / `island.wipe_timer.set`. Every change waits for Allow on VictorLaunch's
 * screen; nothing here can erase anything by itself.
 */
object IslandWipeTimer {
    const val DEFAULT_HOURS = 72L
    const val MIN_HOURS = 2L
    const val MAX_HOURS = 720L

    /** Parameters for `island.wipe_timer.set`, or why they are refused. The same limits VictorLaunch checks again. */
    fun setParameters(enabled: Boolean, hours: Long = DEFAULT_HOURS): Result<JsonObject> {
        if (hours !in MIN_HOURS..MAX_HOURS) {
            return Result.failure(IllegalArgumentException("The time must be between $MIN_HOURS and $MAX_HOURS hours."))
        }
        return Result.success(
            buildJsonObject {
                put("enabled", enabled)
                put("timeout_hours", hours)
            },
        )
    }

    /** The state VictorLaunch reported, or null when the reply isn't one. */
    fun parseState(payload: JsonObject): IslandWipeState? {
        fun bool(k: String) = (payload[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        fun long(k: String) = (payload[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        val available = bool("available") ?: return null
        if (!available) return IslandWipeState(available = false)
        return IslandWipeState(
            available = true,
            enabled = bool("enabled") ?: false,
            timeoutHours = long("timeout_hours") ?: DEFAULT_HOURS,
            remainingMinutes = long("remaining_minutes"),
            workProfile = bool("work_profile") ?: false,
            screenLock = bool("screen_lock") ?: false,
            defaultHome = bool("default_home") ?: false,
            warningsCanShow = bool("warnings_can_show") ?: false,
            wipePending = bool("wipe_pending") ?: false,
        )
    }
}

data class IslandWipeState(
    val available: Boolean,
    val enabled: Boolean = false,
    val timeoutHours: Long = IslandWipeTimer.DEFAULT_HOURS,
    val remainingMinutes: Long? = null,
    val workProfile: Boolean = false,
    val screenLock: Boolean = false,
    val defaultHome: Boolean = false,
    val warningsCanShow: Boolean = false,
    val wipePending: Boolean = false,
) {
    /** Plain words for the settings screen: what needs fixing before the wipe can work, empty when nothing does. */
    fun problems(): List<String> = buildList {
        if (!available) {
            add("This VictorLaunch doesn't have the inactivity wipe yet. Update VictorLaunch.")
            return@buildList
        }
        if (!workProfile) add("There is no Island work profile to protect. Create Island in VictorLaunch first.")
        if (!screenLock) add("Set a screen lock first; without one any swipe counts as an unlock.")
        if (!defaultHome) add("Make VictorLaunch your default home app, so it sees every unlock and can run the wipe.")
        if (enabled && !warningsCanShow) add("VictorLaunch can't show notifications, so the 24 hour and 1 hour warnings won't appear.")
    }
}

/** One line of DroidCommand's own log of wipe-timer requests: when, what was asked, and how it ended. */
data class IslandWipeLogEntry(val atMs: Long, val action: String, val outcome: String) {
    companion object {
        const val MAX_ENTRIES = 50

        /** Newest first, at most [MAX_ENTRIES]. */
        fun append(log: List<IslandWipeLogEntry>, entry: IslandWipeLogEntry): List<IslandWipeLogEntry> =
            (listOf(entry) + log).take(MAX_ENTRIES)
    }
}

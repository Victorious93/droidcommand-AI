package ai.droidcommand.fleet.messenger

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom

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

    /** Parameters for `island.remote_wipe.set`: `enabled` and nothing else. */
    fun remoteWipeParameters(enabled: Boolean): JsonObject = buildJsonObject { put("enabled", enabled) }

    /** Parameters for `phone.wipe.set`: `enabled`, and `timer` only while enabled. */
    fun phoneWipeParameters(enabled: Boolean, timer: Boolean): JsonObject =
        buildJsonObject {
            put("enabled", enabled)
            if (enabled) put("timer", timer)
        }

    private val WIPE_ID = Regex("^[A-Za-z0-9-]{8,64}$")
    private val random = SecureRandom()

    /**
     * The `parameters` for `island.wipe`: VictorLaunch's wrapped envelope (it takes this op only with `destructive: true`,
     * which DroidCommand's plain frame can't carry), naming the controller target and a fresh 128-bit nonce.
     */
    fun wipeEnvelope(wipeId: String, nowMs: Long, op: String = "island.wipe"): Result<JsonObject> {
        require(op == "island.wipe" || op == "phone.wipe") { "not a wipe op" }
        if (!WIPE_ID.matches(wipeId)) return Result.failure(IllegalArgumentException("wipe id must be 8 to 64 letters, digits or -"))
        val nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        return Result.success(
            buildJsonObject {
                put("targetNodeRef", "controller")
                put("op", op)
                putJsonObject("params") { put("wipe_id", wipeId) }
                put("nonce", nonce)
                put("timestampMs", nowMs)
                put("ttlMs", 30_000)
                put("destructive", true)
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
            remoteWipeEnabled = bool("remote_wipe_enabled") ?: false,
            phoneWipeEnabled = bool("phone_wipe_enabled") ?: false,
            phoneWipeOnTimer = bool("phone_wipe_on_timer") ?: false,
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
    val remoteWipeEnabled: Boolean = false,
    val phoneWipeEnabled: Boolean = false,
    val phoneWipeOnTimer: Boolean = false,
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

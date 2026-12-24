package ai.droidcommand.app.fleetworker

import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.IslandWipeLogEntry
import ai.droidcommand.fleet.messenger.LiveCallResult
import ai.droidcommand.fleet.worker.IslandWipeClient
import ai.droidcommand.fleet.worker.IslandWipeOutcome
import ai.droidcommand.fleet.worker.OperationState
import android.content.Context
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject

/**
 * DroidCommand's own log of Island wipe requests (settings changes and remote wipes), newest first, on this phone only.
 * Shared by the Settings card and the fleet worker. Holds no secret: what was asked, when, and how it ended.
 */
class IslandWipeLog(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("island_wipe_log", Context.MODE_PRIVATE)

    @Synchronized
    fun load(): List<IslandWipeLogEntry> =
        runCatching {
            val arr = JSONArray(prefs.getString(KEY_LOG, "[]"))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                IslandWipeLogEntry(o.getLong("at"), o.getString("action"), o.getString("outcome"))
            }
        }.getOrDefault(emptyList())

    @Synchronized
    fun add(action: String, outcome: String, atMs: Long = System.currentTimeMillis()): List<IslandWipeLogEntry> {
        val log = IslandWipeLogEntry.append(load(), IslandWipeLogEntry(atMs, action, outcome))
        val arr = JSONArray()
        log.forEach { arr.put(JSONObject().put("at", it.atMs).put("action", it.action).put("outcome", it.outcome)) }
        prefs.edit().putString(KEY_LOG, arr.toString()).apply()
        return log
    }

    /** What VictorLaunch last said about its remote-wipe switch, as the Settings card read it; null if never read. */
    fun lastKnownRemoteWipe(): Boolean? = if (prefs.contains(KEY_REMOTE)) prefs.getBoolean(KEY_REMOTE, false) else null

    fun rememberRemoteWipe(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMOTE, enabled).apply()
    }

    /** What VictorLaunch last said about its whole-phone wipe switch; null if never read. */
    fun lastKnownPhoneWipe(): Boolean? = if (prefs.contains(KEY_PHONE)) prefs.getBoolean(KEY_PHONE, false) else null

    fun rememberPhoneWipe(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PHONE, enabled).apply()
    }

    private companion object {
        const val KEY_LOG = "log"
        const val KEY_REMOTE = "remote_wipe_enabled"
        const val KEY_PHONE = "phone_wipe_enabled"
    }
}

/**
 * Passes a remote wipe that the fleet worker has already checked (pinned coordinator key, signature over this phone's id,
 * expiry) to VictorLaunch's `island.wipe`. VictorLaunch refuses it unless its owner turned the remote wipe on there.
 */
class VictorLaunchIslandWipe(
    private val controller: () -> FleetMessengerController,
    private val log: IslandWipeLog,
) : IslandWipeClient {
    override fun wipe(wipeId: String): IslandWipeOutcome {
        val out =
            when (val r = controller().callIslandWipe(wipeId)) {
                is LiveCallResult.Success ->
                    when ((r.payload["state"] as? JsonPrimitive)?.content) {
                        "wiping", "already_wiping" -> IslandWipeOutcome("wiping")
                        "no_island" -> IslandWipeOutcome("refused", "there is no Island work profile on this phone")
                        else -> IslandWipeOutcome("failed", "VictorLaunch gave an answer this DroidCommand doesn't know")
                    }
                is LiveCallResult.RemoteError ->
                    when (r.category) {
                        "capability_off" -> IslandWipeOutcome("refused", "the remote wipe is off on this phone")
                        "unauthorized" -> IslandWipeOutcome("refused", "VictorLaunch doesn't trust this DroidCommand")
                        "unsupported_op" -> IslandWipeOutcome("refused", "this VictorLaunch doesn't have the remote wipe yet")
                        else -> IslandWipeOutcome("failed", r.message)
                    }
                is LiveCallResult.Untrusted -> IslandWipeOutcome("refused", "VictorLaunch isn't paired or its signature doesn't match")
                is LiveCallResult.Timeout -> IslandWipeOutcome("failed", "no answer from VictorLaunch")
                else -> IslandWipeOutcome("failed", r.summary())
            }
        log.add("Remote wipe from the coordinator ($wipeId)", out.state + (out.detail?.let { ": $it" } ?: ""))
        return out
    }

    /** What the fleet worker reports for `island.wipe.remote`, from what VictorLaunch last said about its switch. */
    fun operationState(): OperationState =
        when (log.lastKnownRemoteWipe()) {
            true -> OperationState(available = true, granted = true, detail = "VictorLaunch's remote wipe is on")
            false -> OperationState(
                available = false, granted = false, status = "permission_needed",
                reason = "the remote wipe is off in VictorLaunch",
                detail = "Turn on the remote wipe in DroidCommand Settings and Allow it on the phone",
            )
            null -> OperationState(
                available = false, granted = false, status = "permission_needed",
                reason = "the remote wipe hasn't been set up",
                detail = "Open the Island wipe card in DroidCommand Settings",
            )
        }
}

/**
 * Passes a checked remote wipe with scope `phone` to VictorLaunch's `phone.wipe`, which factory-resets a rooted phone
 * only if its owner turned the whole-phone wipe on there, and erases Island instead when root fails.
 */
class VictorLaunchPhoneWipe(
    private val controller: () -> FleetMessengerController,
    private val log: IslandWipeLog,
) : IslandWipeClient {
    override fun wipe(wipeId: String): IslandWipeOutcome {
        val out =
            when (val r = controller().callPhoneWipe(wipeId)) {
                is LiveCallResult.Success ->
                    when ((r.payload["state"] as? JsonPrimitive)?.content) {
                        "resetting" -> IslandWipeOutcome("wiping", "factory reset asked through root")
                        "island_instead" -> IslandWipeOutcome("wiping", "root failed, so Island is being erased instead")
                        "no_island" -> IslandWipeOutcome("failed", "root failed and there is no Island to erase instead")
                        else -> IslandWipeOutcome("failed", "VictorLaunch gave an answer this DroidCommand doesn't know")
                    }
                is LiveCallResult.RemoteError ->
                    when (r.category) {
                        "capability_off" -> IslandWipeOutcome("refused", "the whole-phone wipe is off on this phone")
                        "unauthorized" -> IslandWipeOutcome("refused", "VictorLaunch doesn't trust this DroidCommand")
                        "unsupported_op" -> IslandWipeOutcome("refused", "this VictorLaunch doesn't have the whole-phone wipe yet")
                        else -> IslandWipeOutcome("failed", r.message)
                    }
                is LiveCallResult.Untrusted -> IslandWipeOutcome("refused", "VictorLaunch isn't paired or its signature doesn't match")
                is LiveCallResult.Timeout -> IslandWipeOutcome("failed", "no answer from VictorLaunch")
                else -> IslandWipeOutcome("failed", r.summary())
            }
        log.add("Whole-phone wipe from the coordinator ($wipeId)", out.state + (out.detail?.let { ": $it" } ?: ""))
        return out
    }

    /** What the fleet worker reports for `phone.wipe.remote`. */
    fun operationState(): OperationState =
        when (log.lastKnownPhoneWipe()) {
            true -> OperationState(available = true, granted = true, detail = "VictorLaunch's whole-phone wipe is on")
            else -> OperationState(
                available = false, granted = false, status = "permission_needed",
                reason = "the whole-phone wipe is off in VictorLaunch",
                detail = "Rooted phones only: turn it on in DroidCommand Settings and Allow it on the phone",
            )
        }
}

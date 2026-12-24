package ai.droidcommand.fleet.tools

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.ToolSpec
import ai.droidcommand.fleet.messenger.ExternalNodeCatalog
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.LiveCallResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * The three VictorLaunch Island app calls (Victorious, 24 Dec 2026: "VictorBots asks, DroidCommand sends, VictorLaunch
 * does it"). Apps inside Island only, through VictorLaunch's profile-owner powers; main-profile apps stay on Shizuku.
 * Narrow on purpose so tests need no Android and no transport.
 */
interface IslandAppBridge {
    fun list(): LiveCallResult

    fun change(operation: String, params: JsonObject): LiveCallResult
}

/** Sends over the already-paired, pinned-certificate VictorLaunch channel. Nothing else is reachable through it. */
class ControllerIslandAppBridge(
    private val controller: FleetMessengerController,
    private val catalogId: String = ExternalNodeCatalog.VICTOR_LAUNCH.id,
) : IslandAppBridge {
    override fun list(): LiveCallResult =
        controller.callOwnerGrantedRead(catalogId, ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APPS_LIST, JsonObject(emptyMap()))

    override fun change(operation: String, params: JsonObject): LiveCallResult = when (operation) {
        ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_SET, ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_PERMISSION ->
            controller.callApprovalGated(catalogId, operation, params)
        else -> LiveCallResult.Gated(operation, "$operation is not an Island app change")
    }
}

/** The argument checks, done here before anything is sent. VictorLaunch checks every one again. */
internal object IslandAppParams {
    val ACTIONS = setOf("freeze", "unfreeze", "hide", "unhide")
    val STATES = setOf("granted", "denied", "default")
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val PERMISSION = Regex("^android\\.permission\\.[A-Z][A-Z0-9_]{1,63}$")
    const val SELF = "com.victorious.launch"

    fun packageError(pkg: String): String? = when {
        pkg.length > 255 || !PACKAGE.matches(pkg) -> "package must be an Android package name such as com.example.app."
        pkg == SELF -> "VictorLaunch's own Island copy can't be changed this way."
        else -> null
    }

    fun appSet(input: Map<String, String>): Result<JsonObject> {
        val pkg = input["package"]?.trim().orEmpty()
        val action = input["action"]?.trim().orEmpty()
        packageError(pkg)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (action !in ACTIONS) return Result.failure(IllegalArgumentException("action must be freeze, unfreeze, hide or unhide."))
        return Result.success(
            buildJsonObject {
                put("package", JsonPrimitive(pkg))
                put("action", JsonPrimitive(action))
            },
        )
    }

    fun permission(input: Map<String, String>): Result<JsonObject> {
        val pkg = input["package"]?.trim().orEmpty()
        val permission = input["permission"]?.trim().orEmpty()
        val state = input["state"]?.trim().orEmpty()
        packageError(pkg)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (!PERMISSION.matches(permission)) {
            return Result.failure(IllegalArgumentException("permission must be a full name such as android.permission.CAMERA."))
        }
        if (state !in STATES) return Result.failure(IllegalArgumentException("state must be granted, denied or default."))
        return Result.success(
            buildJsonObject {
                put("package", JsonPrimitive(pkg))
                put("permission", JsonPrimitive(permission))
                put("state", JsonPrimitive(state))
            },
        )
    }
}

/**
 * `island_apps_list`: Island's launchable apps (`package`, `label`, `suspended`). Hidden apps aren't launchable, so
 * they don't appear, and a paused Island lists none.
 */
class IslandAppsListTool(private val bridge: IslandAppBridge) : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "List the apps inside VictorLaunch's Island work profile and whether each is frozen. No input. " +
            "Hidden apps don't appear; a paused Island lists none. Only Island apps, never the owner's personal apps.",
        securityLevel = SecurityLevel.SENSITIVE,
        requiresConfirmation = false,
        requiredInitiator = setOf(Initiator.REMOTE),
        permissionCategory = PermissionCategory.REMOTE_CONTROL,
    )

    override fun execute(input: Map<String, String>): ToolResult {
        if (input.isNotEmpty()) return ToolResult.Failure("island_apps_list takes no input.")
        return when (val result = bridge.list()) {
            is LiveCallResult.Success -> ToolResult.Success(JSON.encodeToString(JsonObject.serializer(), result.payload))
            else -> ToolResult.Failure(explainIsland(result))
        }
    }

    companion object {
        const val NAME = "island_apps_list"
    }
}

/**
 * `island_app_set` and `island_app_permission`: ask VictorLaunch for one change to one Island app. Every change waits
 * for Allow on VictorLaunch's screen, on top of the COMPANION_EXEC Allow. A reply of `sent` means VictorLaunch handed
 * the change to Island's own copy, which doesn't answer back, so it is never reported as done.
 */
class IslandAppChangeTool(
    private val bridge: IslandAppBridge,
    private val operation: String,
    override val spec: ToolSpec,
    private val parse: (Map<String, String>) -> Result<JsonObject>,
) : Tool {
    override fun execute(input: Map<String, String>): ToolResult {
        val params = parse(input).getOrElse { return ToolResult.Failure(it.message ?: "Invalid arguments.") }
        return when (val result = bridge.change(operation, params)) {
            is LiveCallResult.Success -> when ((result.payload["state"] as? JsonPrimitive)?.contentOrNull) {
                "sent" -> ToolResult.Success(
                    "The owner allowed it and VictorLaunch passed the change to Island. Island doesn't answer back, " +
                        "so check with island_apps_list before saying a freeze or unfreeze took effect.",
                )
                else -> ToolResult.Failure("VictorLaunch answered with an unexpected state. Do not assume the change was made.")
            }
            else -> ToolResult.Failure(explainIsland(result))
        }
    }

    companion object {
        const val SET_NAME = "island_app_set"
        const val PERMISSION_NAME = "island_app_permission"
    }
}

object IslandAppTools {
    fun all(bridge: IslandAppBridge): List<Tool> = listOf(
        IslandAppsListTool(bridge),
        IslandAppChangeTool(
            bridge,
            ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_SET,
            changeSpec(
                IslandAppChangeTool.SET_NAME,
                "Freeze, unfreeze, hide or unhide one app inside VictorLaunch's Island. Input: package, action " +
                    "(freeze|unfreeze|hide|unhide). The owner must tap Allow on the phone; Island apps only.",
            ),
            IslandAppParams::appSet,
        ),
        IslandAppChangeTool(
            bridge,
            ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_PERMISSION,
            changeSpec(
                IslandAppChangeTool.PERMISSION_NAME,
                "Set one runtime permission of one app inside VictorLaunch's Island. Input: package, permission (full name such " +
                    "as android.permission.CAMERA), state (granted|denied|default). granted and denied lock it; default gives it " +
                    "back to the app's prompt. The owner must tap Allow on the phone. Android may ignore a grant of a sensor " +
                    "permission (location, camera, microphone, body sensors) in a work profile.",
            ),
            IslandAppParams::permission,
        ),
    )

    private fun changeSpec(name: String, description: String) = ToolSpec(
        name = name,
        description = description,
        securityLevel = SecurityLevel.SENSITIVE,
        // COMPANION_EXEC already asked for Allow here, and VictorLaunch asks again for every change.
        requiresConfirmation = false,
        requiredInitiator = setOf(Initiator.REMOTE),
        permissionCategory = PermissionCategory.REMOTE_CONTROL,
    )
}

private fun explainIsland(result: LiveCallResult): String = when (result) {
    is LiveCallResult.RemoteError -> when (result.category) {
        "confirmation_required" -> "The owner didn't allow it on the phone. Nothing changed."
        "expired" -> "The owner didn't answer on the phone in time. Nothing changed."
        "not_available" -> "Island is missing or paused, so nothing changed."
        "unauthorized" -> "VictorLaunch refused this app as its controller."
        "invalid_parameters" -> "VictorLaunch refused the arguments: ${result.message}"
        "unsupported_op" -> "This VictorLaunch doesn't have Island app control yet. Update VictorLaunch."
        else -> "VictorLaunch refused: ${result.category ?: result.message}"
    }
    is LiveCallResult.Untrusted -> "VictorLaunch is not paired or its install changed: ${result.message}"
    is LiveCallResult.Timeout -> "VictorLaunch did not answer in time. Do not assume anything changed."
    is LiveCallResult.Gated -> result.message
    else -> "VictorLaunch call failed: ${result.summary()}"
}

private val JSON = Json { encodeDefaults = true }

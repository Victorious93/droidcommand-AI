package ai.droidcommand.remotecontrol

import ai.droidcommand.rootforge.BRIDGE_PROTOCOL_MAJOR
import ai.droidcommand.rootforge.BRIDGE_PROTOCOL_MINOR
import ai.droidcommand.rootforge.BridgeResponse
import ai.droidcommand.security.KnownNodeSigningCatalog
import ai.droidcommand.security.SigningCertSha256
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Inbound controller bridge (`ai.droidcommand.app.action.BRIDGE`), **read-only**.
 *
 * Answers `node.status.get` (the status tray this app has collected) and `capabilities.get`
 * for callers whose package **and** signing certificate match a pinned row. Every other
 * operation is `unsupported_op`: this path never runs a command, changes a setting or
 * pairs anything. Caller identity comes from the transport (`Message.sendingUid`), never
 * from the payload.
 *
 * Order: identity → envelope → replay (nonce + timestamp + ttl) → operation.
 */
class ControllerStatusBridge(
    private val tray: RemoteStatusTray,
    private val replayGuard: ReplayGuard = ReplayGuard(),
    private val pinnedCallers: Map<String, List<String>> = DEFAULT_PINNED_CALLERS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** True when [packageName] is pinned and one of [certSha256] matches its pin. */
    fun isTrusted(packageName: String?, certSha256: List<String>): Boolean {
        if (packageName.isNullOrBlank()) return false
        val pins = pinnedCallers[packageName].orEmpty().mapNotNull { SigningCertSha256.parse(it) }
        if (pins.isEmpty()) return false
        val incoming = certSha256.mapNotNull { SigningCertSha256.parse(it) }.toSet()
        return pins.any { it in incoming }
    }

    /**
     * Handles one request. [callerPackage] is null when the uid maps to no package or to a
     * shared uid (several packages); both are refused.
     */
    fun handle(callerPackage: String?, callerCertSha256: List<String>, rawRequest: String?): String {
        val parsed = rawRequest?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val requestId = parsed?.get("request_id")?.let { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotBlank() } ?: ""
        if (!isTrusted(callerPackage, callerCertSha256)) {
            return error(RemoteErrorCategory.UNAUTHORIZED, requestId, "caller package or signing certificate is not pinned")
        }
        if (parsed == null || requestId.isEmpty()) {
            return error(RemoteErrorCategory.INVALID_PARAMETERS, requestId, "request is not a BridgeRequest")
        }
        val major = (parsed["protocol_major"] as? JsonPrimitive)?.intOrNull
        if (major != BRIDGE_PROTOCOL_MAJOR) {
            return error(RemoteErrorCategory.INVALID_PARAMETERS, requestId, "protocol_major must be $BRIDGE_PROTOCOL_MAJOR")
        }
        val operation = (parsed["operation"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (operation !in OPERATIONS) {
            return error(RemoteErrorCategory.UNSUPPORTED_OP, requestId, "this bridge only answers ${OPERATIONS.joinToString()}")
        }
        val auth = Auth.from(parsed["parameters"] as? JsonObject)
            ?: return error(RemoteErrorCategory.INVALID_PARAMETERS, requestId, "nonce (32 hex) and timestamp are required")
        when (val replay = replayGuard.check(callerPackage!!, auth.nonce, auth.timestampMs, auth.ttlMs)) {
            is ReplayDecision.Reject -> return error(replay.category, requestId, replay.category.wire)
            ReplayDecision.Accept -> Unit
        }
        return when (operation) {
            OP_STATUS -> NodeStatusSnapshotCodec.encodeBridgeResponse(
                snapshots = tray.publish(nowMs()),
                requestId = requestId,
                nodeId = CONTROLLER_NODE_ID,
                aggregated = true,
            )
            else -> capabilities(requestId)
        }
    }

    private fun capabilities(requestId: String): String {
        val result = buildJsonObject {
            put("protocolMajor", BRIDGE_PROTOCOL_MAJOR)
            put("protocolMinor", BRIDGE_PROTOCOL_MINOR)
            put("nodeId", CONTROLLER_NODE_ID)
            put(
                "operations",
                buildJsonArray {
                    OPERATIONS.forEach { op ->
                        add(
                            buildJsonObject {
                                put("name", op)
                                put("remoteAllowed", true)
                                put("requiresConfirm", false)
                                put("destructive", false)
                            },
                        )
                    }
                },
            )
        }
        val response = BridgeResponse(
            protocolMajor = BRIDGE_PROTOCOL_MAJOR,
            requestId = requestId,
            nodeId = CONTROLLER_NODE_ID,
            ok = true,
            result = result,
        )
        return json.encodeToString(BridgeResponse.serializer(), response)
    }

    private fun error(category: RemoteErrorCategory, requestId: String, message: String): String =
        NodeStatusSnapshotCodec.encodeBridgeError(category, requestId, message)

    private data class Auth(val nonce: String, val timestampMs: Long, val ttlMs: Long) {
        companion object {
            /** Accepts the flat v1.1 fields and the ratified nested `auth { nonce, issuedAt, ttlMs }`. */
            fun from(parameters: JsonObject?): Auth? {
                if (parameters == null) return null
                val nested = parameters["auth"] as? JsonObject
                fun str(key: String) = (nested?.get(key) as? JsonPrimitive)?.contentOrNull
                    ?: (parameters[key] as? JsonPrimitive)?.contentOrNull
                fun long(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
                    (nested?.get(key) as? JsonPrimitive)?.longOrNull ?: (parameters[key] as? JsonPrimitive)?.longOrNull
                }
                val nonce = str("nonce")?.takeIf { FleetRemoteEnvelope.NONCE_128_BIT.matches(it) } ?: return null
                val ts = long("issuedAt", "timestampMs") ?: return null
                val ttl = long("ttlMs") ?: FleetRemoteEnvelope.DEFAULT_TTL_MS
                return Auth(nonce, ts, ttl)
            }
        }
    }

    companion object {
        const val ACTION = FleetRemoteEnvelope.CONTROLLER_BRIDGE_ACTION
        const val CONTROLLER_NODE_ID = "controller"
        const val OP_STATUS = "node.status.get"
        const val OP_CAPABILITIES = "capabilities.get"
        val OPERATIONS = listOf(OP_STATUS, OP_CAPABILITIES)

        /**
         * Only VictorLaunch reads the tray today. Its debug key lives in its CI secrets
         * (never committed), so this pin is a real identity check. Release cert TBD.
         */
        val DEFAULT_PINNED_CALLERS: Map<String, List<String>> = mapOf(
            "com.victorious.launch" to listOf(KnownNodeSigningCatalog.VICTOR_LAUNCH_DEBUG_SHA256),
        )
    }
}

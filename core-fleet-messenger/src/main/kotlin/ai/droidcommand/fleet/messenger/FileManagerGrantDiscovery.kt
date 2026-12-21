package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.FailureKind
import ai.droidcommand.rootforge.RootForgeResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom

/** VictorFiles #84 wire contract. No tree URIs, paths, file bytes or grant creation. */
internal object FileManagerGrantDiscovery {
    const val CAPABILITIES = "filemanager.capabilities.get"
    val INSTANCE_READS = setOf(CAPABILITIES, "filemanager.status")
    private val instancePattern = Regex("fm-[0-9a-f]{32}")
    private val grantPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val random = SecureRandom()

    fun isAlias(node: PairedNode): Boolean =
        node.nodeId == ExternalNodeCatalog.FILE_MANAGER.nodeId &&
            node.packageName in ExternalNodeCatalog.FILE_MANAGER.packages &&
            node.action == MessengerWire.defaultAction(node.packageName)

    fun isInstanceId(id: String): Boolean = instancePattern.matches(id)

    fun instanceId(data: JsonObject): String? =
        (data["node_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(::isInstanceId)

    fun enabled(data: JsonObject): Boolean? {
        val value = data["enabled"] as? JsonPrimitive ?: return null
        if (value.isString) return null
        return when (value.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    fun validScope(args: JsonObject): Boolean =
        args.keys == setOf("botId", "conversationId") &&
            args.values.all { value ->
                val id = value as? JsonPrimitive
                id != null && id.isString && id.content.length in 1..128 &&
                    id.content.none { it.isWhitespace() || it.isISOControl() }
            }

    fun envelope(instanceId: String, args: JsonObject): JsonObject {
        require(isInstanceId(instanceId) && validScope(args))
        val nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        return buildJsonObject {
            put("targetNodeRef", instanceId)
            put("actionRef", ExternalNodeCatalog.FILE_MANAGER_GRANT_DISCOVERY)
            put("args", args)
            put("nonce", nonce)
            put("timestampMs", System.currentTimeMillis())
            put("ttlMs", 30_000)
            put("destructive", false)
        }
    }

    fun validateGrants(payload: JsonObject): BridgeResult<JsonObject> {
        val ids = payload["grantIds"] as? JsonArray
        if (payload.keys != setOf("grantIds") || ids == null || ids.size > 128 ||
            ids.any { it !is JsonPrimitive || !it.isString || !grantPattern.matches(it.content) } ||
            ids.toSet().size != ids.size
        ) {
            return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "Invalid File Manager grant discovery result")
        }
        return RootForgeResult.Success(payload)
    }
}

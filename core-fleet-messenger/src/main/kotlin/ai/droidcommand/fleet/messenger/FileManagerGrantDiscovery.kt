package ai.droidcommand.fleet.messenger

import ai.droidcommand.rootforge.FailureKind
import ai.droidcommand.rootforge.RootForgeResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom

/** VictorFiles #84/#86 scoped metadata wire contract. No tree URIs, paths, file bytes or grant creation. */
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

    private fun isHandle(value: JsonElement?): Boolean =
        value is JsonPrimitive && value.isString && grantPattern.matches(value.content)

    fun validArguments(operation: String, args: JsonObject): Boolean {
        return when (operation) {
            ExternalNodeCatalog.FILE_MANAGER_GRANT_DISCOVERY -> validScope(args)
            ExternalNodeCatalog.FILE_MANAGER_REVIEW -> {
                args.keys == setOf("botId", "conversationId", "grantId", "attachmentHandle") &&
                    validScope(JsonObject(args.filterKeys { it == "botId" || it == "conversationId" })) &&
                    isHandle(args["grantId"]) && isHandle(args["attachmentHandle"])
            }
            ExternalNodeCatalog.FILE_MANAGER_FOLDER_LIST -> {
                val required = setOf("botId", "conversationId", "grantId")
                args.keys.containsAll(required) && (args.keys - required - "folderHandle" - "selectAttachments").isEmpty() &&
                    ("selectAttachments" !in args || args["selectAttachments"] == JsonPrimitive(true)) &&
                    validScope(JsonObject(args.filterKeys { it == "botId" || it == "conversationId" })) &&
                    isHandle(args["grantId"]) &&
                    ("folderHandle" !in args || isHandle(args["folderHandle"]))
            }
            else -> false
        }
    }

    fun envelope(instanceId: String, operation: String, args: JsonObject): JsonObject {
        require(isInstanceId(instanceId) && validArguments(operation, args))
        val nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        return buildJsonObject {
            put("targetNodeRef", instanceId)
            put("actionRef", operation)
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

    private fun validName(name: String): Boolean =
        name.length in 1..160 && name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

    fun validateReview(payload: JsonObject, args: JsonObject): BridgeResult<JsonObject> {
        fun field(key: String) = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (payload.keys != setOf("attachmentHandle", "displayName", "mime", "data_b64") ||
            payload["attachmentHandle"] != args["attachmentHandle"] ||
            !validName(field("displayName").orEmpty()) ||
            field("mime").orEmpty().length !in 1..128 ||
            field("data_b64").orEmpty().length !in 4..174764
        ) {
            return RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "Invalid file review response")
        }
        return RootForgeResult.Success(payload)
    }

    fun validateFolders(payload: JsonObject, selection: Boolean): BridgeResult<JsonObject> {
        val entries = payload["entries"] as? JsonArray
        val limited = payload["limited"] as? JsonPrimitive
        if (payload.keys != setOf("entries", "limited") || entries == null || entries.size > 32 ||
            limited == null || limited.isString || limited.content !in setOf("true", "false")
        ) {
            return malformedFolders()
        }
        val handles = mutableSetOf<String>()
        for (entry in entries) {
            val row = entry as? JsonObject ?: return malformedFolders()
            val name = row["displayName"] as? JsonPrimitive ?: return malformedFolders()
            val directory = row["directory"] as? JsonPrimitive ?: return malformedFolders()
            if (!name.isString || !validName(name.content) || directory.isString) return malformedFolders()
            when (directory.content) {
                "true" -> {
                    if (row.keys != setOf("displayName", "directory", "folderHandle") ||
                        !isHandle(row["folderHandle"]) ||
                        !handles.add((row.getValue("folderHandle") as JsonPrimitive).content)
                    ) {
                        return malformedFolders()
                    }
                }
                "false" -> {
                    val fields = setOf("displayName", "directory")
                    if (selection) {
                        val handle = row["attachmentHandle"] as? JsonPrimitive ?: return malformedFolders()
                        if (row.keys != fields + "attachmentHandle" || !isHandle(handle) || !handles.add(handle.content)) {
                            return malformedFolders()
                        }
                    } else if (row.keys != fields) {
                        return malformedFolders()
                    }
                }
                else -> return malformedFolders()
            }
        }
        return RootForgeResult.Success(payload)
    }

    private fun malformedFolders(): BridgeResult<JsonObject> =
        RootForgeResult.Failure(FailureKind.MALFORMED_RESPONSE, "Invalid File Manager folder metadata result")
}

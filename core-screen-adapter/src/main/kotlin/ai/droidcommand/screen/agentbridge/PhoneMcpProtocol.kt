package ai.droidcommand.screen.agentbridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One HTTP answer: [body] null means 202 Accepted with no body (a notification or a response from the client). */
data class McpHttpReply(val status: Int, val body: String?)

/**
 * The Model Context Protocol, JSON-RPC 2.0 over the Streamable HTTP transport with plain JSON responses (no SSE
 * stream, no server-sent requests, no session id), for three tools: `phone_read_screen`, `phone_act`, `phone_end`.
 * Small and hand-written on purpose: this runs inside the app, and the MCP SDK's HTTP server would pull Ktor in.
 *
 * Every tool goes to [PhoneAgentBridge], which holds all the rules. This class only translates.
 */
class PhoneMcpProtocol(
    private val bridge: PhoneAgentBridge,
    private val serverVersion: String = "1.0.0",
    /** Set for dock mode: different wording, no per-step approval, and the `phone_screen` tool. */
    private val dock: DockController? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var clientName: String = "A coding agent"

    fun handle(body: String): McpHttpReply {
        val parsed = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            return error(JsonNull, PARSE_ERROR, "Parse error", status = 400)
        }
        if (parsed is JsonArray) return error(JsonNull, INVALID_REQUEST, "Batches are not supported", status = 400)
        val msg = parsed as? JsonObject ?: return error(JsonNull, INVALID_REQUEST, "Expected a JSON-RPC object", status = 400)
        val id = msg["id"]
        val method = (msg["method"] as? JsonPrimitive)?.contentOrNull
        if (method == null) {
            // A response or error from the client: this server never sends requests, so there is nothing to match.
            return McpHttpReply(202, null)
        }
        if (id == null || id is JsonNull) {
            // Notifications (notifications/initialized, notifications/cancelled, ...) need no answer.
            return McpHttpReply(202, null)
        }
        val params = msg["params"] as? JsonObject ?: JsonObject(emptyMap())
        return when (method) {
            "initialize" -> initialize(id, params)
            "ping" -> result(id, JsonObject(emptyMap()))
            "tools/list" -> result(id, buildJsonObject { put("tools", if (dock == null) TOOLS else DOCK_TOOLS) })
            "tools/call" -> callTool(id, params)
            else -> error(id, METHOD_NOT_FOUND, "Method not found: ${method.take(60)}")
        }
    }

    private fun initialize(id: JsonElement, params: JsonObject): McpHttpReply {
        val asked = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        val version = if (asked in SUPPORTED_VERSIONS) asked!! else SUPPORTED_VERSIONS.first()
        val info = params["clientInfo"] as? JsonObject
        clientName = PhoneAgentBridge.cleanClient((info?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty())
        return result(
            id,
            buildJsonObject {
                put("protocolVersion", version)
                putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
                putJsonObject("serverInfo") {
                    put("name", "droidcommand-phone")
                    put("version", serverVersion)
                }
                put("instructions", if (dock == null) INSTRUCTIONS else DOCK_INSTRUCTIONS)
            },
        )
    }

    private fun callTool(id: JsonElement, params: JsonObject): McpHttpReply {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull ?: return error(id, INVALID_PARAMS, "Missing tool name")
        val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val reply = when (name) {
            "phone_read_screen" -> bridge.readScreen(clientName)
            "phone_act" -> bridge.act(clientName, args.toFields())
            "phone_end" -> bridge.end()
            "phone_screen" -> panel(args) ?: return error(id, INVALID_PARAMS, "Unknown tool or panel value")
            else -> return error(id, INVALID_PARAMS, "Unknown tool: ${name.take(60)}")
        }
        return result(
            id,
            buildJsonObject {
                putJsonArray("content") {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", reply.text)
                        },
                    )
                }
                put("isError", reply.refused)
            },
        )
    }

    /** Dock mode only: darken or light the panel. Lighting is always allowed with the dock key. */
    private fun panel(args: JsonObject): BridgeReply? {
        val controller = dock ?: return null
        return when ((args["panel"] as? JsonPrimitive)?.contentOrNull) {
            "on" ->
                if (controller.light()) BridgeReply("The screen is on.") else BridgeReply("This phone could not turn the screen on.", refused = true)
            "off" -> {
                val refusal = controller.refusal()
                when {
                    refusal != null -> BridgeReply(refusal, refused = true)
                    controller.darken() -> BridgeReply("The screen is off. The phone is still awake.")
                    else -> BridgeReply("This phone could not turn the screen off. It needs Shizuku.", refused = true)
                }
            }
            else -> null
        }
    }

    private fun JsonObject.toFields(): Map<String, String> = buildMap {
        for ((key, value) in this@toFields) {
            if (key !in ACT_KEYS) continue
            val text = when (value) {
                is JsonPrimitive -> value.contentOrNull
                else -> null
            } ?: continue
            put(key, text)
        }
    }

    private fun result(id: JsonElement, result: JsonElement) = McpHttpReply(
        200,
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString(),
    )

    private fun error(id: JsonElement, code: Int, message: String, status: Int = 200) = McpHttpReply(
        status,
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }.toString(),
    )

    companion object {
        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602

        /** Newest first; the first is answered when a client asks for a version this server does not know. */
        val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

        private val ACT_KEYS = setOf("action", "reason", "element", "text", "direction", "package")

        const val INSTRUCTIONS =
            "Operates this Android phone's screen for its owner, one step at a time. Call phone_read_screen, choose ONE " +
                "step with phone_act using an element number from that read, then read again. The owner approves the " +
                "session and every step on the phone; a Deny or no answer means nothing happened. Screens with " +
                "passwords, sign-in codes, payments, permission prompts or Send/Pay/Delete buttons are refused: tell " +
                "the owner those steps are theirs. Call phone_end when finished."

        const val DOCK_INSTRUCTIONS =
            "Operates a docked Android phone for its owner, one step at a time, over the USB cable. Call " +
                "phone_read_screen, choose ONE step with phone_act using an element number from that read, then read " +
                "again. Steps run without asking, so only do what the owner asked for. Screens with passwords, sign-in " +
                "codes, payments or permission prompts, and buttons that send, post, agree, sign in, buy or delete, are " +
                "refused: tell the owner those steps are theirs. phone_screen lights or darkens the display."

        private fun schema(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject {
            put("type", "object")
            build()
        }

        val TOOLS: JsonArray = buildJsonArray {
            add(
                buildJsonObject {
                    put("name", "phone_read_screen")
                    put("description", "Read the phone's current screen as numbered elements. The first read asks the owner to allow the session.")
                    put("inputSchema", schema { putJsonObject("properties") {} })
                },
            )
            add(
                buildJsonObject {
                    put("name", "phone_act")
                    put(
                        "description",
                        "Propose ONE step on the screen you just read. It runs only after the owner taps Allow on the phone. " +
                            "tap needs element; type needs text (into the focused field); scroll needs direction; " +
                            "open_app needs package; back and home need nothing else; done ends the session.",
                    )
                    put(
                        "inputSchema",
                        schema {
                            putJsonObject("properties") {
                                putJsonObject("action") {
                                    put("type", "string")
                                    putJsonArray("enum") { listOf("tap", "type", "scroll", "back", "home", "open_app", "done").forEach { add(it) } }
                                }
                                putJsonObject("reason") {
                                    put("type", "string")
                                    put("description", "Why, in a few words. Shown to the owner.")
                                }
                                putJsonObject("element") {
                                    put("type", "integer")
                                    put("description", "Element number from phone_read_screen (tap).")
                                }
                                putJsonObject("text") {
                                    put("type", "string")
                                    put("description", "Text to type (type). Never a password or card number.")
                                }
                                putJsonObject("direction") {
                                    put("type", "string")
                                    putJsonArray("enum") { listOf("up", "down", "left", "right").forEach { add(it) } }
                                }
                                putJsonObject("package") {
                                    put("type", "string")
                                    put("description", "Android package name (open_app).")
                                }
                            }
                            putJsonArray("required") {
                                add("action")
                                add("reason")
                            }
                        },
                    )
                },
            )
            add(
                buildJsonObject {
                    put("name", "phone_end")
                    put("description", "End the session. The next read asks the owner again.")
                    put("inputSchema", schema { putJsonObject("properties") {} })
                },
            )
        }

        /** [TOOLS] reworded for dock mode, plus `phone_screen`. */
        val DOCK_TOOLS: JsonArray = buildJsonArray {
            TOOLS.forEach { tool ->
                val fields = (tool as JsonObject).toMutableMap()
                when ((fields["name"] as JsonPrimitive).content) {
                    "phone_read_screen" -> fields["description"] = JsonPrimitive("Read the phone's current screen as numbered elements.")
                    "phone_act" -> fields["description"] = JsonPrimitive(
                        "Do ONE step on the screen you just read. It runs at once. " +
                            "tap needs element; type needs text (into the focused field); scroll needs direction (up or down); " +
                            "open_app needs package; back and home need nothing else; done ends the session.",
                    )
                    "phone_end" -> fields["description"] = JsonPrimitive("End the session.")
                }
                add(JsonObject(fields))
            }
            add(
                buildJsonObject {
                    put("name", "phone_screen")
                    put("description", "Turn the display panel on or off. The phone stays awake either way.")
                    put(
                        "inputSchema",
                        schema {
                            putJsonObject("properties") {
                                putJsonObject("panel") {
                                    put("type", "string")
                                    putJsonArray("enum") { listOf("on", "off").forEach { add(it) } }
                                }
                            }
                            putJsonArray("required") { add("panel") }
                        },
                    )
                },
            )
        }
    }
}

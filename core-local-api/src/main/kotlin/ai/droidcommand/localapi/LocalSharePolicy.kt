package ai.droidcommand.localapi

import kotlinx.serialization.json.JsonObject

/**
 * Hard limits on what the on-phone model server will do: text from the loaded local model only.
 * No tools, no phone actions, no cloud providers, no settings changes.
 */
object LocalSharePolicy {
    const val TOOLS_REFUSED =
        "This server only generates text from the on-phone model. It does not run tools, " +
            "change settings, send messages, or read files."

    const val NO_MODEL =
        "No on-phone model is loaded. Open Models, pick a GGUF or LiteRT-LM file, and use it in Chat first. " +
            "This server never sends your request to a cloud model, never runs tools, and never uses a " +
            "custom assistant's skill or tool list."

    const val DISABLED =
        "Share on-phone model is off. Turn it on under Advanced → Built-in features."

    val TOOL_KEYS = setOf(
        "tools",
        "tool_choice",
        "functions",
        "function_call",
        "parallel_tool_calls",
    )

    fun hasToolFields(root: JsonObject): Boolean = TOOL_KEYS.any { it in root }

    fun noCloudFallback(): Boolean = true
}

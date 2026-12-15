package ai.droidcommand.quickcommands

/**
 * Layer 2: parse a local model's reply into one allow-listed action.
 * Unknown names, messaging/call names, and excluded apps are refused.
 * Never calls a network. The model text is untrusted.
 */
object LocalFunctionCallParser {
    private val toolCall = Regex("<tool_call>\\s*(\\{.*?})\\s*</tool_call>", RegexOption.DOT_MATCHES_ALL)

    fun systemPrompt(): String = buildString {
        appendLine("Pick at most one phone action from this fixed list. Reply with JSON only.")
        appendLine("Format: {\"name\":\"flashlight_on\"} or {\"name\":\"set_alarm\",\"arguments\":{\"hour\":\"7\",\"minute\":\"0\"}}")
        appendLine("If none fit, reply {\"name\":\"none\"}. Never invent an action. Never send a message or make a call.")
        appendLine("Actions:")
        QuickActions.all.forEach { action ->
            append("- ").append(action.id).append(": ").append(action.whatItDoes).append('\n')
        }
    }

    fun parse(modelText: String?, phrase: String): QuickMatch? {
        if (modelText.isNullOrBlank()) return null
        val body = extractJson(modelText) ?: return null
        val name = readName(body) ?: return null
        if (name == "none" || name == "unknown") return null
        if (name.lowercase() in QuickActions.neverAllowedNames) return null
        val spec = QuickActions.byId[name] ?: return null
        val args = readArguments(body, spec) ?: return null
        return QuickMatch(spec, args, QuickMatchSource.LOCAL_MODEL, phrase)
    }

    private fun extractJson(text: String): String? {
        toolCall.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        val trimmed = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return trimmed.substring(start, end + 1)
    }

    private fun readName(json: String): String? {
        val m = Regex("\"name\"\\s*:\\s*\"([A-Za-z0-9_.-]{1,64})\"").find(json) ?: return null
        return m.groupValues[1]
    }

    private fun readArguments(json: String, spec: QuickActionSpec): Map<String, String>? {
        val argsBlock = Regex("\"arguments\"\\s*:\\s*\\{([^}]*)}").find(json)?.groupValues?.getOrNull(1).orEmpty()
        val found = linkedMapOf<String, String>()
        Regex("\"([A-Za-z0-9_]{1,32})\"\\s*:\\s*\"([^\"]{0,32})\"").findAll(argsBlock).forEach { m ->
            found[m.groupValues[1]] = m.groupValues[2]
        }
        Regex("\"([A-Za-z0-9_]{1,32})\"\\s*:\\s*(\\d{1,4})").findAll(argsBlock).forEach { m ->
            found.putIfAbsent(m.groupValues[1], m.groupValues[2])
        }
        if (found.keys.any { it !in spec.argumentKeys }) return null
        if (spec.id == QuickActions.SET_ALARM.id) {
            val hour = found["hour"]?.toIntOrNull() ?: return null
            val minute = found["minute"]?.toIntOrNull() ?: 0
            if (hour !in 0..23 || minute !in 0..59) return null
            return mapOf("hour" to hour.toString(), "minute" to minute.toString())
        }
        return if (spec.argumentKeys.isEmpty()) emptyMap() else found
    }
}

/** Optional on-phone model. Implementations must never call a cloud or PC host. */
interface QuickCommandLocalAsk {
    fun available(): Boolean

    /** Model text, or null if nothing on this phone can answer. */
    fun ask(system: String, user: String): String?
}

object UnavailableLocalAsk : QuickCommandLocalAsk {
    override fun available(): Boolean = false
    override fun ask(system: String, user: String): String? = null
}

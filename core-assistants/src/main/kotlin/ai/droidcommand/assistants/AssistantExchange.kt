package ai.droidcommand.assistants

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/**
 * Share and import of custom assistants as plain text or JSON only.
 *
 * Allowed on the wire: name, instructions, glyph, colour, model source /
 * ids, optional temperature and length, and *names* of tools and skills.
 * Never: scripts, API keys, tokens, passwords, or URLs that download
 * anything.
 *
 * An imported assistant always starts **disabled**, with tool and skill
 * permissions stripped (names are kept only as [CustomAssistant.declaredTools]
 * / [declaredSkills] so the owner can tick them again after reading the
 * preview).
 */
object AssistantExchange {
    const val KIND = "droidcommand.assistant"
    const val VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    private val secretKeyNames = setOf(
        "apikey", "api_key", "api-key", "token", "secret", "password", "passwd",
        "auth", "authorization", "bearer", "credential", "credentials",
    )
    private val urlKeyNames = setOf("url", "uri", "href", "download", "endpoint", "link")
    private val scriptKeyNames = setOf("script", "code", "payload", "shell", "command")
    private val urlValue = Regex("""(?i)^\s*(https?|ftp|file)://\S+\s*$""")

    fun export(assistant: CustomAssistant): String = exportObject(assistant).toString()

    fun exportPlain(assistant: CustomAssistant): String = buildString {
        appendLine("Name: ${assistant.name}")
        appendLine("Icon: ${assistant.glyph.name.lowercase()}")
        appendLine("Color: ${assistant.accent.name.lowercase()}")
        appendLine("Model: ${assistant.model.source.name.lowercase()}")
        assistant.model.providerId?.takeIf { it.isNotBlank() }?.let { appendLine("Provider: $it") }
        assistant.model.modelId?.takeIf { it.isNotBlank() }?.let { appendLine("Model id: $it") }
        assistant.temperature?.let { appendLine("Temperature: $it") }
        assistant.maxOutputTokens?.let { appendLine("Max tokens: $it") }
        val tools = assistant.allowedTools?.sorted().orEmpty()
        if (tools.isNotEmpty()) appendLine("Tools: ${tools.joinToString(", ")}")
        val skills = assistant.allowedSkills?.sorted().orEmpty()
        if (skills.isNotEmpty()) appendLine("Skills: ${skills.joinToString(", ")}")
        appendLine()
        append(assistant.instructions.trim())
    }

    /**
     * Parse without storing. Always reports the full contents first. Does not
     * enable the assistant or grant any tool.
     */
    fun preview(text: String): AssistantImportResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return AssistantImportResult.Failure("Paste the assistant as JSON or plain text.")
        if (trimmed.length > 64_000) return AssistantImportResult.Failure("This text is too large to import.")
        return if (looksLikeJson(trimmed)) previewJson(trimmed) else previewPlain(trimmed)
    }

    /**
     * Turns a preview into a stored assistant. Always disabled, always with
     * empty [CustomAssistant.allowedTools] / [allowedSkills].
     */
    fun commit(preview: AssistantImportPreview, id: String = UUID.randomUUID().toString()): CustomAssistant =
        CustomAssistant(
            id = id,
            name = preview.name,
            instructions = preview.instructions,
            glyph = preview.glyph,
            accent = preview.accent,
            model = preview.model,
            temperature = preview.temperature,
            maxOutputTokens = preview.maxOutputTokens,
            allowedTools = emptySet(),
            allowedSkills = emptySet(),
            declaredTools = preview.declaredTools,
            declaredSkills = preview.declaredSkills,
            enabled = false,
            builtIn = false,
        )

    fun exportHasNoSecrets(text: String): Boolean {
        val lower = text.lowercase()
        if ("apikey" in lower || "api_key" in lower || "api-key" in lower) return false
        if ("\"token\"" in lower || "password" in lower) return false
        if ("bearer " in lower) return false
        if (urlValue.containsMatchIn(text)) return false
        return true
    }

    private fun exportObject(assistant: CustomAssistant): JsonObject {
        val fields = linkedMapOf<String, JsonElement>(
            "kind" to JsonPrimitive(KIND),
            "version" to JsonPrimitive(VERSION),
            "name" to JsonPrimitive(assistant.name),
            "instructions" to JsonPrimitive(assistant.instructions),
            "icon" to JsonPrimitive(assistant.glyph.name.lowercase()),
            "color" to JsonPrimitive(assistant.accent.name.lowercase()),
            "model" to JsonObject(
                mapOf(
                    "source" to JsonPrimitive(assistant.model.source.name.lowercase()),
                    "providerId" to JsonPrimitive(assistant.model.providerId.orEmpty()),
                    "modelId" to JsonPrimitive(assistant.model.modelId.orEmpty()),
                ),
            ),
        )
        assistant.temperature?.let { fields["temperature"] = JsonPrimitive(it) }
        assistant.maxOutputTokens?.let { fields["maxOutputTokens"] = JsonPrimitive(it) }
        val tools = assistant.allowedTools?.sorted().orEmpty()
        fields["tools"] = JsonArray(tools.map { JsonPrimitive(it) })
        val skills = assistant.allowedSkills?.sorted().orEmpty()
        fields["skills"] = JsonArray(skills.map { JsonPrimitive(it) })
        return JsonObject(fields)
    }

    private fun looksLikeJson(text: String): Boolean {
        val first = text.firstOrNull { !it.isWhitespace() } ?: return false
        return first == '{' || first == '['
    }

    private fun previewJson(text: String): AssistantImportResult {
        val element = runCatching { json.parseToJsonElement(text) }.getOrElse {
            return AssistantImportResult.Failure("This is not valid JSON.")
        }
        val obj = when (element) {
            is JsonObject -> element
            is JsonArray -> element.firstOrNull() as? JsonObject
                ?: return AssistantImportResult.Failure("This JSON has no assistant object.")
            else -> return AssistantImportResult.Failure("This JSON is not an assistant.")
        }
        val stripped = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        for (key in obj.keys) {
            val folded = key.lowercase().replace("-", "").replace("_", "")
            when {
                folded in secretKeyNames.map { it.replace("-", "").replace("_", "") } -> {
                    stripped += key
                    warnings += "Dropped \"$key\" (secrets are never imported)."
                }
                key.lowercase() in urlKeyNames -> {
                    stripped += key
                    warnings += "Dropped \"$key\" (import cannot include download URLs)."
                }
                key.lowercase() in scriptKeyNames -> {
                    stripped += key
                    warnings += "Dropped \"$key\" (import cannot include scripts)."
                }
            }
        }
        obj.values.forEach { value ->
            val s = (value as? JsonPrimitive)?.contentOrNull ?: return@forEach
            if (urlValue.matches(s)) {
                warnings += "A URL value was ignored. Assistants cannot download anything."
            }
        }
        val name = obj.string("name")?.trim().orEmpty()
        val instructions = obj.string("instructions")?.trim().orEmpty()
        val problem = AssistantLimits.validate(name, instructions, obj.double("temperature"), obj.int("maxOutputTokens"))
        if (problem != null) return AssistantImportResult.Failure(problem)
        val tools = obj.stringList("tools")
        val skills = obj.stringList("skills")
        if (tools.isNotEmpty()) {
            warnings += "Listed tools are shown only. They stay off until you tick them again."
        }
        if (skills.isNotEmpty()) {
            warnings += "Listed skills are shown only. They stay off until you tick them again."
        }
        warnings += "This imported assistant starts off. Read everything below before you turn it on."
        val preview = AssistantImportPreview(
            name = name,
            instructions = instructions,
            glyph = AssistantGlyph.fromWire(obj.string("icon")),
            accent = AssistantAccent.fromWire(obj.string("color")),
            model = parseModel(obj["model"]),
            temperature = obj.double("temperature"),
            maxOutputTokens = obj.int("maxOutputTokens"),
            declaredTools = tools,
            declaredSkills = skills,
            strippedFields = stripped.distinct(),
            warnings = warnings.distinct(),
            raw = text,
        )
        return AssistantImportResult.Ready(preview)
    }

    private fun previewPlain(text: String): AssistantImportResult {
        val lines = text.lines()
        var name = "Imported assistant"
        var instructions = text
        val headerEnd = lines.indexOfFirst { it.isBlank() }.takeIf { it >= 0 } ?: lines.size
        val headers = lines.take(headerEnd)
        val body = lines.drop(headerEnd).dropWhile { it.isBlank() }.joinToString("\n").trim()
        var glyph = AssistantGlyph.CHAT
        var accent = AssistantAccent.BLUE
        var source = AssistantModelSource.CURRENT
        var providerId: String? = null
        var modelId: String? = null
        var temperature: Double? = null
        var maxTokens: Int? = null
        val tools = mutableListOf<String>()
        val skills = mutableListOf<String>()
        var sawHeaders = false
        for (raw in headers) {
            val eq = raw.indexOf(':')
            if (eq <= 0) continue
            val key = raw.substring(0, eq).trim().lowercase()
            val value = raw.substring(eq + 1).trim()
            when (key) {
                "name" -> {
                    name = value
                    sawHeaders = true
                }
                "icon" -> glyph = AssistantGlyph.fromWire(value)
                "color", "colour" -> accent = AssistantAccent.fromWire(value)
                "model" -> source = runCatching { AssistantModelSource.valueOf(value.uppercase()) }
                    .getOrDefault(AssistantModelSource.CURRENT)
                "provider" -> providerId = value.ifBlank { null }
                "model id", "modelid" -> modelId = value.ifBlank { null }
                "temperature" -> temperature = value.toDoubleOrNull()
                "max tokens", "maxtokens", "length" -> maxTokens = value.toIntOrNull()
                "tools" -> tools += value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                "skills" -> skills += value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                "apikey", "api key", "token", "password", "url", "script" ->
                    return AssistantImportResult.Failure("Plain text import cannot include $key.")
            }
        }
        if (sawHeaders && body.isNotBlank()) instructions = body
        val problem = AssistantLimits.validate(name, instructions, temperature, maxTokens)
        if (problem != null) return AssistantImportResult.Failure(problem)
        val warnings = mutableListOf("This imported assistant starts off. Read everything below before you turn it on.")
        if (tools.isNotEmpty()) warnings += "Listed tools are shown only. They stay off until you tick them again."
        if (skills.isNotEmpty()) warnings += "Listed skills are shown only. They stay off until you tick them again."
        return AssistantImportResult.Ready(
            AssistantImportPreview(
                name = name,
                instructions = instructions,
                glyph = glyph,
                accent = accent,
                model = AssistantModelChoice(source, providerId, modelId),
                temperature = temperature,
                maxOutputTokens = maxTokens,
                declaredTools = tools,
                declaredSkills = skills,
                warnings = warnings,
                raw = text,
            ),
        )
    }

    private fun parseModel(element: JsonElement?): AssistantModelChoice {
        val obj = element as? JsonObject ?: return AssistantModelChoice.CURRENT
        val sourceRaw = obj.string("source") ?: "current"
        val source = runCatching { AssistantModelSource.valueOf(sourceRaw.uppercase()) }
            .getOrDefault(AssistantModelSource.CURRENT)
        val provider = obj.string("providerId")?.trim()?.takeIf { it.isNotEmpty() }
        val model = obj.string("modelId")?.trim()?.takeIf { it.isNotEmpty() }
        return AssistantModelChoice(source, provider, model)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.double(key: String): Double? = string(key)?.toDoubleOrNull()

    private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()

    private fun JsonObject.stringList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { name -> name.isNotEmpty() } }
    }
}

data class AssistantImportPreview(
    val name: String,
    val instructions: String,
    val glyph: AssistantGlyph,
    val accent: AssistantAccent,
    val model: AssistantModelChoice,
    val temperature: Double?,
    val maxOutputTokens: Int?,
    val declaredTools: List<String>,
    val declaredSkills: List<String>,
    val strippedFields: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val raw: String,
)

sealed class AssistantImportResult {
    data class Ready(val preview: AssistantImportPreview) : AssistantImportResult()

    data class Failure(val reason: String) : AssistantImportResult()
}

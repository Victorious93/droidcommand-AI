package ai.droidcommand.assistants

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

interface AssistantStore {
    fun list(): List<CustomAssistant>

    fun load(id: String): CustomAssistant?

    fun save(assistant: CustomAssistant)

    fun delete(id: String): Boolean

    fun activeId(): String

    fun setActiveId(id: String)
}

class InMemoryAssistantStore(
    initial: List<CustomAssistant> = listOf(DefaultAssistants.builtIn()),
    active: String = DefaultAssistants.ID,
) : AssistantStore {
    private val lock = Any()
    private val assistants = initial.associateBy { it.id }.toMutableMap()
    private var active = active

    override fun list(): List<CustomAssistant> = synchronized(lock) {
        ensureDefaultLocked()
        ordered(assistants.values.toList())
    }

    override fun load(id: String): CustomAssistant? = synchronized(lock) {
        ensureDefaultLocked()
        assistants[id]
    }

    override fun save(assistant: CustomAssistant) = synchronized(lock) {
        ensureDefaultLocked()
        val stored = if (assistant.id == DefaultAssistants.ID) assistant.copy(builtIn = true, enabled = true) else assistant
        assistants[stored.id] = stored
    }

    override fun delete(id: String): Boolean = synchronized(lock) {
        if (id == DefaultAssistants.ID) return false
        val removed = assistants.remove(id) != null
        if (removed && active == id) active = DefaultAssistants.ID
        removed
    }

    override fun activeId(): String = synchronized(lock) {
        ensureDefaultLocked()
        if (assistants[active] == null) active = DefaultAssistants.ID
        active
    }

    override fun setActiveId(id: String) = synchronized(lock) {
        ensureDefaultLocked()
        active = if (assistants[id] != null) id else DefaultAssistants.ID
    }

    private fun ensureDefaultLocked() {
        if (!assistants.containsKey(DefaultAssistants.ID)) {
            assistants[DefaultAssistants.ID] = DefaultAssistants.builtIn()
        }
    }
}

/**
 * One JSON file of assistants plus the active id. A missing or unreadable
 * file yields only the built-in default. The default cannot be deleted.
 */
class JsonFileAssistantStore(private val file: Path) : AssistantStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    override fun list(): List<CustomAssistant> = synchronized(lock) { ordered(snapshot().assistants) }

    override fun load(id: String): CustomAssistant? = synchronized(lock) { snapshot().assistants.firstOrNull { it.id == id } }

    override fun save(assistant: CustomAssistant) = synchronized(lock) {
        val state = snapshot()
        val stored = if (assistant.id == DefaultAssistants.ID) {
            assistant.copy(builtIn = true, enabled = true)
        } else {
            assistant.copy(builtIn = false)
        }
        val next = state.assistants.filterNot { it.id == stored.id } + stored
        write(state.copy(assistants = next))
    }

    override fun delete(id: String): Boolean = synchronized(lock) {
        if (id == DefaultAssistants.ID) return false
        val state = snapshot()
        if (state.assistants.none { it.id == id }) return false
        val nextActive = if (state.activeId == id) DefaultAssistants.ID else state.activeId
        write(state.copy(assistants = state.assistants.filterNot { it.id == id }, activeId = nextActive))
        true
    }

    override fun activeId(): String = synchronized(lock) { snapshot().activeId }

    override fun setActiveId(id: String) = synchronized(lock) {
        val state = snapshot()
        val next = if (state.assistants.any { it.id == id }) id else DefaultAssistants.ID
        write(state.copy(activeId = next))
    }

    private fun snapshot(): Stored {
        if (!Files.isRegularFile(file)) return Stored.EMPTY
        val text = runCatching { file.readText() }.getOrElse { return Stored.EMPTY }
        return decode(text)
    }

    private fun write(state: Stored) {
        val parent = file.parent
        if (parent != null) Files.createDirectories(parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        tmp.writeText(encode(state.withDefault()))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    internal fun decode(text: String): Stored {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return Stored.EMPTY
        val assistants = (root["assistants"] as? JsonArray)
            ?.mapNotNull { runCatching { readAssistant(it.jsonObject) }.getOrNull() }
            .orEmpty()
        val active = root["activeId"]?.jsonPrimitive?.contentOrNull ?: DefaultAssistants.ID
        return Stored(assistants, active).withDefault()
    }

    internal fun encode(state: Stored): String {
        val ready = state.withDefault()
        return JsonObject(
            mapOf(
                "version" to JsonPrimitive(1),
                "activeId" to JsonPrimitive(ready.activeId),
                "assistants" to JsonArray(ready.assistants.map { writeAssistant(it) }),
            ),
        ).toString()
    }

    private fun readAssistant(obj: JsonObject): CustomAssistant? {
        val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val source = runCatching {
            AssistantModelSource.valueOf(obj.obj("model")?.str("source")?.uppercase() ?: "CURRENT")
        }.getOrDefault(AssistantModelSource.CURRENT)
        val restrictTools = obj.containsKey("allowedTools")
        val restrictSkills = obj.containsKey("allowedSkills")
        return CustomAssistant(
            id = id,
            name = name,
            instructions = obj.str("instructions").orEmpty(),
            glyph = AssistantGlyph.fromWire(obj.str("icon")),
            accent = AssistantAccent.fromWire(obj.str("color")),
            model = AssistantModelChoice(
                source = source,
                providerId = obj.obj("model")?.str("providerId")?.takeIf { it.isNotBlank() },
                modelId = obj.obj("model")?.str("modelId")?.takeIf { it.isNotBlank() },
            ),
            temperature = obj.str("temperature")?.toDoubleOrNull(),
            maxOutputTokens = obj.str("maxOutputTokens")?.toIntOrNull(),
            allowedTools = if (restrictTools) obj.strings("allowedTools").toSet() else null,
            allowedSkills = if (restrictSkills) obj.strings("allowedSkills").toSet() else null,
            declaredTools = obj.strings("declaredTools"),
            declaredSkills = obj.strings("declaredSkills"),
            enabled = obj.str("enabled") != "false",
            builtIn = id == DefaultAssistants.ID,
        )
    }

    private fun writeAssistant(assistant: CustomAssistant): JsonObject {
        val fields = linkedMapOf<String, kotlinx.serialization.json.JsonElement>(
            "id" to JsonPrimitive(assistant.id),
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
            "enabled" to JsonPrimitive(assistant.enabled),
            "declaredTools" to JsonArray(assistant.declaredTools.map { JsonPrimitive(it) }),
            "declaredSkills" to JsonArray(assistant.declaredSkills.map { JsonPrimitive(it) }),
        )
        assistant.temperature?.let { fields["temperature"] = JsonPrimitive(it) }
        assistant.maxOutputTokens?.let { fields["maxOutputTokens"] = JsonPrimitive(it) }
        assistant.allowedTools?.let { fields["allowedTools"] = JsonArray(it.sorted().map { name -> JsonPrimitive(name) }) }
        assistant.allowedSkills?.let { fields["allowedSkills"] = JsonArray(it.sorted().map { name -> JsonPrimitive(name) }) }
        return JsonObject(fields)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.strings(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { name -> name.isNotEmpty() } }
    }

    data class Stored(val assistants: List<CustomAssistant>, val activeId: String) {
        fun withDefault(): Stored {
            val with = if (assistants.any { it.id == DefaultAssistants.ID }) {
                assistants.map { if (it.id == DefaultAssistants.ID) it.copy(builtIn = true, enabled = true) else it }
            } else {
                listOf(DefaultAssistants.builtIn()) + assistants
            }
            val active = if (with.any { it.id == activeId }) activeId else DefaultAssistants.ID
            return Stored(ordered(with), active)
        }

        companion object {
            val EMPTY = Stored(listOf(DefaultAssistants.builtIn()), DefaultAssistants.ID)
        }
    }
}

private fun ordered(assistants: List<CustomAssistant>): List<CustomAssistant> =
    assistants.sortedWith(compareBy({ if (it.isDefault()) 0 else 1 }, { it.name.lowercase() }, { it.id }))

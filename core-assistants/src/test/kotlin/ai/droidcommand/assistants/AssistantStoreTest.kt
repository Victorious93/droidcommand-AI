package ai.droidcommand.assistants

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantStoreTest {
    @Test
    fun `in-memory store starts with the default assistant only`() {
        val store = InMemoryAssistantStore()
        val listed = store.list()
        assertEquals(1, listed.size)
        assertTrue(DefaultAssistants.matchesCurrentChat(listed.single()))
        assertEquals(DefaultAssistants.ID, store.activeId())
    }

    @Test
    fun `file store missing file is the default assistant`() {
        val dir = Files.createTempDirectory("assistants")
        val store = JsonFileAssistantStore(dir.resolve("missing.json"))
        val listed = store.list()
        assertEquals(1, listed.size)
        assertTrue(DefaultAssistants.matchesCurrentChat(listed.single()))
        assertEquals(DefaultAssistants.ID, store.activeId())
    }

    @Test
    fun `file store round-trips a custom assistant and the active id`() {
        val file = Files.createTempDirectory("assistants").resolve("assistants.json")
        val first = JsonFileAssistantStore(file)
        val custom = CustomAssistant(
            id = "coder",
            name = "Coder",
            instructions = "Be terse.",
            glyph = AssistantGlyph.CODE,
            accent = AssistantAccent.CYAN,
            model = AssistantModelChoice(AssistantModelSource.LOCAL, modelId = "llama"),
            temperature = 0.2,
            maxOutputTokens = 256,
            allowedTools = setOf("notes_save"),
            allowedSkills = setOf("summarize"),
            enabled = true,
        )
        first.save(custom)
        first.setActiveId("coder")
        val second = JsonFileAssistantStore(file)
        val loaded = second.load("coder")
        assertNotNull(loaded)
        assertEquals("Coder", loaded.name)
        assertEquals("Be terse.", loaded.instructions)
        assertEquals(AssistantGlyph.CODE, loaded.glyph)
        assertEquals(AssistantAccent.CYAN, loaded.accent)
        assertEquals(AssistantModelSource.LOCAL, loaded.model.source)
        assertEquals("llama", loaded.model.modelId)
        assertEquals(0.2, loaded.temperature)
        assertEquals(256, loaded.maxOutputTokens)
        assertEquals(setOf("notes_save"), loaded.allowedTools)
        assertEquals(setOf("summarize"), loaded.allowedSkills)
        assertEquals("coder", second.activeId())
        assertTrue(second.list().any { it.isDefault() })
        val encoded = Files.readString(file)
        assertFalse(encoded.contains("api_key", ignoreCase = true))
        assertFalse(encoded.contains("password", ignoreCase = true))
        assertFalse(encoded.contains("externalControlEnabled"))
    }

    @Test
    fun `corrupt file falls back to the default assistant`() {
        val file = Files.createTempDirectory("assistants").resolve("assistants.json")
        Files.writeString(file, "this is not json {\"activeId\":\"hack\"}")
        val store = JsonFileAssistantStore(file)
        assertEquals(1, store.list().size)
        assertTrue(DefaultAssistants.matchesCurrentChat(store.list().single()))
        assertEquals(DefaultAssistants.ID, store.activeId())
    }

    @Test
    fun `the default assistant cannot be deleted`() {
        val store = InMemoryAssistantStore()
        assertFalse(store.delete(DefaultAssistants.ID))
        assertEquals(DefaultAssistants.ID, store.list().single().id)
    }

    @Test
    fun `deleting the active custom assistant returns to default`() {
        val store = InMemoryAssistantStore()
        store.save(CustomAssistant(id = "a", name = "A", instructions = "x"))
        store.setActiveId("a")
        assertTrue(store.delete("a"))
        assertEquals(DefaultAssistants.ID, store.activeId())
        assertNull(store.load("a"))
    }
}

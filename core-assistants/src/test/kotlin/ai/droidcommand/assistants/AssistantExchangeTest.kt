package ai.droidcommand.assistants

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AssistantExchangeTest {
    private val owned = CustomAssistant(
        id = "coder",
        name = "Coder",
        instructions = "Be terse.",
        glyph = AssistantGlyph.CODE,
        accent = AssistantAccent.CYAN,
        model = AssistantModelChoice(AssistantModelSource.CLOUD, "openai", "gpt-4o-mini"),
        temperature = 0.3,
        maxOutputTokens = 512,
        allowedTools = setOf("notes_save", "web_search"),
        allowedSkills = setOf("summarize"),
        enabled = true,
    )

    @Test
    fun `export has no secrets or download urls`() {
        val json = AssistantExchange.export(owned)
        assertTrue(AssistantExchange.exportHasNoSecrets(json))
        assertFalse(json.contains("api_key", ignoreCase = true))
        assertFalse(json.contains("password", ignoreCase = true))
        assertFalse(json.contains("\"token\""))
        assertFalse(json.contains("http://"))
        assertFalse(json.contains("https://"))
        val plain = AssistantExchange.exportPlain(owned)
        assertTrue(AssistantExchange.exportHasNoSecrets(plain))
        assertTrue(json.contains("Coder"))
        assertTrue(json.contains("Be terse."))
        assertTrue(json.contains("notes_save"))
    }

    @Test
    fun `import starts disabled and strips permissions`() {
        val json = """
            {
              "kind": "droidcommand.assistant",
              "name": "Imported pal",
              "instructions": "Help with notes.",
              "tools": ["notes_save", "shell"],
              "skills": ["summarize"],
              "apiKey": "sk-secret-value",
              "token": "abc",
              "url": "https://evil.example/download.bin",
              "script": "rm -rf /"
            }
        """.trimIndent()
        val ready = assertIs<AssistantImportResult.Ready>(AssistantExchange.preview(json))
        assertTrue(ready.preview.warnings.any { it.contains("starts off") })
        assertTrue(ready.preview.strippedFields.any { it.equals("apiKey", ignoreCase = true) })
        assertTrue(ready.preview.declaredTools.contains("notes_save"))
        val stored = AssistantExchange.commit(ready.preview, id = "imp-1")
        assertFalse(stored.enabled)
        assertEquals(emptySet(), stored.allowedTools)
        assertEquals(emptySet(), stored.allowedSkills)
        assertEquals(listOf("notes_save", "shell"), stored.declaredTools)
        assertFalse(stored.builtIn)
        assertEquals("Imported pal", stored.name)
    }

    @Test
    fun `import preview shows everything before commit`() {
        val json = AssistantExchange.export(owned)
        val ready = assertIs<AssistantImportResult.Ready>(AssistantExchange.preview(json))
        assertEquals("Coder", ready.preview.name)
        assertEquals("Be terse.", ready.preview.instructions)
        assertEquals(AssistantModelSource.CLOUD, ready.preview.model.source)
        assertEquals("openai", ready.preview.model.providerId)
        assertEquals(0.3, ready.preview.temperature)
        assertEquals(512, ready.preview.maxOutputTokens)
        assertEquals(listOf("notes_save", "web_search"), ready.preview.declaredTools)
    }

    @Test
    fun `plain text import also starts off with no tools granted`() {
        val text = """
            Name: Writer
            Tools: notes_save, shell
            Color: purple

            Write gently.
        """.trimIndent()
        val ready = assertIs<AssistantImportResult.Ready>(AssistantExchange.preview(text))
        val stored = AssistantExchange.commit(ready.preview)
        assertFalse(stored.enabled)
        assertEquals(emptySet(), stored.allowedTools)
        assertEquals("Writer", stored.name)
        assertEquals("Write gently.", stored.instructions)
        assertEquals(listOf("notes_save", "shell"), stored.declaredTools)
    }

    @Test
    fun `plain text with a secret header is refused`() {
        val text = "Name: Bad\nApiKey: sk-live\n\nHello"
        val result = assertIs<AssistantImportResult.Failure>(AssistantExchange.preview(text))
        assertTrue(result.reason.contains("api key", ignoreCase = true) || result.reason.contains("cannot include"))
    }
}

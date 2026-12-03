package ai.droidcommand.app.companionassist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class CompanionAssistModelsTest {
    private val clouds = listOf(
        ConfiguredCloud("openai", "OpenAI", "gpt-4o-mini"),
        ConfiguredCloud("openrouter", "OpenRouter (free models)", "openrouter/free"),
    )
    private val entries = CompanionAssistModels.build(listOf("abc" to "Tiny"), clouds)

    @Test
    fun `list is built from configured models with ids labels and providers`() {
        assertEquals(
            listOf("local:abc", "openai:gpt-4o-mini", "openrouter:openrouter/free"),
            entries.map { it.model.id },
        )
        assertEquals(listOf("local", "openai", "openrouter"), entries.map { it.model.provider })
    }

    @Test
    fun `nothing configured gives an empty list`() {
        assertEquals(emptyList(), CompanionAssistModels.build(emptyList(), emptyList()))
    }

    @Test
    fun `list never contains a secret field`() {
        val text = entries.joinToString { it.model.toString() }
        assertFalse(text.contains("key", ignoreCase = true))
        assertFalse(text.contains("http", ignoreCase = true))
    }

    @Test
    fun `omitted model means the default path`() {
        assertEquals(CompanionModelChoice.UseDefault, CompanionAssistModels.resolve(null, entries))
    }

    @Test
    fun `known id resolves to its target`() {
        val choice = CompanionAssistModels.resolve("openai:gpt-4o-mini", entries)
        val selected = assertIs<CompanionModelChoice.Selected>(choice)
        assertEquals(CompanionModelTarget.Cloud("openai", "gpt-4o-mini"), selected.entry.target)
        val local = assertIs<CompanionModelChoice.Selected>(CompanionAssistModels.resolve("local:abc", entries))
        assertEquals(CompanionModelTarget.Local("abc"), local.entry.target)
    }

    @Test
    fun `unknown or empty id is unknown with no fallback`() {
        assertEquals(CompanionModelChoice.Unknown, CompanionAssistModels.resolve("gpt-9", entries))
        assertEquals(CompanionModelChoice.Unknown, CompanionAssistModels.resolve("", entries))
        assertEquals(CompanionModelChoice.Unknown, CompanionAssistModels.resolve("local:abc", emptyList()))
    }

    @Test
    fun `default id follows the chat pick when it is available`() {
        assertEquals("local:abc", CompanionAssistModels.defaultId(entries, "abc", "openai") { "gpt-4o-mini" })
        assertEquals("openai:gpt-4o-mini", CompanionAssistModels.defaultId(entries, null, "openai") { "gpt-4o-mini" })
    }

    @Test
    fun `default id is null when the pick is not configured`() {
        assertNull(CompanionAssistModels.defaultId(entries, "gone", "openai") { "gpt-4o-mini" })
        assertNull(CompanionAssistModels.defaultId(entries, null, "groq") { "llama" })
        assertNull(CompanionAssistModels.defaultId(entries, null, null) { null })
    }
}

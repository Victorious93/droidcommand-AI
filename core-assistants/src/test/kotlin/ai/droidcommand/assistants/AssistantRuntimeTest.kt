package ai.droidcommand.assistants

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantRuntimeTest {
    private val inventory = AssistantModelInventory(
        cloudProviderIds = setOf("openai", "anthropic"),
        cloudProvidersWithKeys = setOf("openai"),
        localModelIds = setOf("llama-local"),
        pcHostIds = setOf("ollama"),
    )

    @Test
    fun `the built-in default matches current chat behaviour`() {
        val assistant = DefaultAssistants.builtIn()
        assertTrue(DefaultAssistants.matchesCurrentChat(assistant))
        assertEquals(AssistantModelDecision.UseCurrent, AssistantRuntime.modelDecision(assistant, inventory, featureOn = true))
        assertNull(AssistantRuntime.systemPrompt(assistant, skillPrompt = null, featureOn = true))
        assertEquals("skill body", AssistantRuntime.systemPrompt(assistant, skillPrompt = "skill body", featureOn = true))
        assertEquals(AssistantGeneration(), AssistantRuntime.generation(assistant, featureOn = true))
        assertNull(assistant.allowedTools)
        assertNull(assistant.allowedSkills)
    }

    @Test
    fun `feature off uses the default even if a custom assistant is active`() {
        val store = InMemoryAssistantStore()
        store.save(CustomAssistant(id = "x", name = "X", instructions = "secret persona", enabled = true))
        store.setActiveId("x")
        val active = AssistantRuntime.active(store, featureOn = false)
        assertTrue(DefaultAssistants.matchesCurrentChat(active))
        assertEquals(emptyList(), AssistantRuntime.selectable(store, featureOn = false))
        assertNull(AssistantRuntime.systemPrompt(store.load("x")!!, null, featureOn = false))
        assertEquals(AssistantModelDecision.UseCurrent, AssistantRuntime.modelDecision(store.load("x")!!, inventory, false))
    }

    @Test
    fun `no silent model fallback when a named model is missing`() {
        val missingLocal = CustomAssistant(
            id = "gone",
            name = "Gone",
            model = AssistantModelChoice(AssistantModelSource.LOCAL, modelId = "not-installed"),
            enabled = true,
        )
        val decision = AssistantRuntime.modelDecision(missingLocal, inventory, featureOn = true)
        val unavailable = assertIs<AssistantModelDecision.Unavailable>(decision)
        assertTrue(unavailable.message.startsWith(AssistantModelResolver.UNAVAILABLE_PREFIX))
        assertTrue(unavailable.message.contains("not on this phone") || unavailable.message.contains("not available"))
        assertEquals(AssistantModelResolver.UNAVAILABLE_PREFIX, unavailable.message.take(AssistantModelResolver.UNAVAILABLE_PREFIX.length))
    }

    @Test
    fun `a missing cloud key is not replaced by another provider`() {
        val grok = CustomAssistant(
            id = "g",
            name = "G",
            model = AssistantModelChoice(AssistantModelSource.CLOUD, "anthropic", "claude"),
            enabled = true,
        )
        val decision = AssistantRuntime.modelDecision(grok, inventory, featureOn = true)
        val unavailable = assertIs<AssistantModelDecision.Unavailable>(decision)
        assertTrue(unavailable.message.contains("No API key"))
        assertTrue(unavailable.message.startsWith(AssistantModelResolver.UNAVAILABLE_PREFIX))
    }

    @Test
    fun `an available local model is used as named`() {
        val local = CustomAssistant(
            id = "l",
            name = "L",
            model = AssistantModelChoice(AssistantModelSource.LOCAL, modelId = "llama-local"),
            enabled = true,
        )
        val decision = AssistantRuntime.modelDecision(local, inventory, featureOn = true)
        assertEquals(AssistantModelDecision.UseLocal("llama-local"), decision)
    }

    @Test
    fun `a disabled imported assistant is not the active one`() {
        val store = InMemoryAssistantStore()
        val imported = AssistantExchange.commit(
            (AssistantExchange.preview("""{"name":"Pal","instructions":"Hi","tools":["shell"]}""") as AssistantImportResult.Ready).preview,
            id = "pal",
        )
        store.save(imported)
        store.setActiveId("pal")
        val active = AssistantRuntime.active(store, featureOn = true)
        assertEquals(DefaultAssistants.ID, active.id)
        assertFalseEnabled(imported)
    }

    @Test
    fun `custom instructions are added only when the feature is on`() {
        val custom = CustomAssistant(id = "c", name = "Coach", instructions = "Be encouraging.", enabled = true)
        val prompt = AssistantRuntime.systemPrompt(custom, skillPrompt = "skill", featureOn = true)
        assertTrue(prompt!!.contains("Coach"))
        assertTrue(prompt.contains("Be encouraging."))
        assertTrue(prompt.contains("skill"))
    }

    private fun assertFalseEnabled(assistant: CustomAssistant) {
        kotlin.test.assertFalse(assistant.enabled)
        kotlin.test.assertEquals(emptySet<String>(), assistant.allowedTools)
    }
}

package ai.droidcommand.assistants

/**
 * How Chat uses a selected assistant. Feature-off and the built-in default
 * both leave Chat's current system prompt, tools, model, and generation
 * settings unchanged.
 */
object AssistantRuntime {
    fun selectable(store: AssistantStore, featureOn: Boolean): List<CustomAssistant> {
        if (!featureOn) return emptyList()
        return store.list().filter { it.enabled || it.builtIn }
    }

    fun active(store: AssistantStore, featureOn: Boolean): CustomAssistant {
        if (!featureOn) return DefaultAssistants.builtIn()
        val id = store.activeId()
        val found = store.load(id)
        if (found == null || (!found.enabled && !found.builtIn)) {
            return DefaultAssistants.builtIn()
        }
        return found
    }

    fun systemPrompt(assistant: CustomAssistant, skillPrompt: String?, featureOn: Boolean): String? {
        if (!featureOn || DefaultAssistants.matchesCurrentChat(assistant)) {
            return skillPrompt?.takeIf { it.isNotBlank() }
        }
        val parts = listOfNotNull(
            skillPrompt?.takeIf { it.isNotBlank() },
            assistant.instructions.trim().takeIf { it.isNotEmpty() }?.let { body ->
                "You are \"${assistant.name.trim()}\", a custom assistant in DroidCommand.\n$body"
            },
        )
        return parts.joinToString("\n\n").ifBlank { null }
    }

    fun generation(assistant: CustomAssistant, featureOn: Boolean): AssistantGeneration {
        if (!featureOn || DefaultAssistants.matchesCurrentChat(assistant) || (!assistant.enabled && !assistant.builtIn)) {
            return AssistantGeneration()
        }
        return AssistantGeneration(assistant.temperature, assistant.maxOutputTokens)
    }

    fun modelDecision(
        assistant: CustomAssistant,
        inventory: AssistantModelInventory,
        featureOn: Boolean,
    ): AssistantModelDecision {
        if (!featureOn || DefaultAssistants.matchesCurrentChat(assistant)) {
            return AssistantModelDecision.UseCurrent
        }
        return AssistantModelResolver.resolve(assistant.model, inventory)
    }

    fun label(assistant: CustomAssistant): String = assistant.name
}

data class AssistantGeneration(
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
)

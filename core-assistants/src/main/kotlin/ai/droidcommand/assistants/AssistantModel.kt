package ai.droidcommand.assistants

/**
 * Where an assistant wants Chat to send a turn.
 *
 * [CURRENT] means "whatever Chat already has selected" — that is today's
 * behaviour and the built-in default assistant uses it. Named sources never
 * silently fall over to another source when missing.
 */
enum class AssistantModelSource {
    CURRENT,
    CLOUD,
    LOCAL,
    PC,
}

data class AssistantModelChoice(
    val source: AssistantModelSource = AssistantModelSource.CURRENT,
    /** Cloud provider id, PC host kind id, or unused for CURRENT/LOCAL. */
    val providerId: String? = null,
    /** Cloud model name or on-device model id. Unused for CURRENT. */
    val modelId: String? = null,
) {
    fun describe(): String = when (source) {
        AssistantModelSource.CURRENT -> "the model already selected in Chat"
        AssistantModelSource.CLOUD -> listOfNotNull(providerId, modelId).joinToString(" · ").ifBlank { "a cloud model" }
        AssistantModelSource.LOCAL -> modelId?.takeIf { it.isNotBlank() } ?: "an on-device model"
        AssistantModelSource.PC -> listOfNotNull(providerId, modelId).joinToString(" · ").ifBlank { "a PC-hosted model" }
    }

    companion object {
        val CURRENT = AssistantModelChoice()
    }
}

/** What is actually on this install right now. No network lookup. */
data class AssistantModelInventory(
    val cloudProviderIds: Set<String> = emptySet(),
    val cloudProvidersWithKeys: Set<String> = emptySet(),
    val localModelIds: Set<String> = emptySet(),
    val pcHostIds: Set<String> = emptySet(),
)

sealed class AssistantModelDecision {
    data object UseCurrent : AssistantModelDecision()

    data class UseCloud(val providerId: String, val modelId: String) : AssistantModelDecision()

    data class UseLocal(val modelId: String) : AssistantModelDecision()

    data class UsePc(val hostId: String, val modelId: String?) : AssistantModelDecision()

    data class Unavailable(val message: String) : AssistantModelDecision()
}

object AssistantModelResolver {
    const val UNAVAILABLE_PREFIX = "This assistant's model is not available. "

    fun resolve(choice: AssistantModelChoice, inventory: AssistantModelInventory): AssistantModelDecision =
        when (choice.source) {
            AssistantModelSource.CURRENT -> AssistantModelDecision.UseCurrent
            AssistantModelSource.CLOUD -> resolveCloud(choice, inventory)
            AssistantModelSource.LOCAL -> resolveLocal(choice, inventory)
            AssistantModelSource.PC -> resolvePc(choice, inventory)
        }

    private fun resolveCloud(choice: AssistantModelChoice, inventory: AssistantModelInventory): AssistantModelDecision {
        val provider = choice.providerId?.trim().orEmpty()
        val model = choice.modelId?.trim().orEmpty()
        if (provider.isEmpty() || model.isEmpty()) {
            return unavailable("Pick a cloud provider and model for this assistant, or choose another assistant.")
        }
        if (provider !in inventory.cloudProviderIds) {
            return unavailable("The cloud provider \"$provider\" is not one this app knows. Pick another model.")
        }
        if (provider !in inventory.cloudProvidersWithKeys) {
            return unavailable("No API key is saved for \"$provider\". Add one in Settings, or pick another model.")
        }
        return AssistantModelDecision.UseCloud(provider, model)
    }

    private fun resolveLocal(choice: AssistantModelChoice, inventory: AssistantModelInventory): AssistantModelDecision {
        val id = choice.modelId?.trim().orEmpty()
        if (id.isEmpty()) {
            return unavailable("This assistant has no on-device model picked. Choose one in Chat options.")
        }
        if (id !in inventory.localModelIds) {
            return unavailable("The on-device model for this assistant is not on this phone. Import it, or pick another model.")
        }
        return AssistantModelDecision.UseLocal(id)
    }

    private fun resolvePc(choice: AssistantModelChoice, inventory: AssistantModelInventory): AssistantModelDecision {
        val host = choice.providerId?.trim().orEmpty()
        if (host.isEmpty()) {
            return unavailable("This assistant has no PC server picked. Save one under Settings → PC-hosted models.")
        }
        if (host !in inventory.pcHostIds) {
            return unavailable("The PC-hosted model for this assistant is not saved. Open Settings → PC-hosted models, or pick another model.")
        }
        return AssistantModelDecision.UsePc(host, choice.modelId?.trim()?.takeIf { it.isNotEmpty() })
    }

    private fun unavailable(detail: String): AssistantModelDecision.Unavailable =
        AssistantModelDecision.Unavailable(UNAVAILABLE_PREFIX + detail)
}

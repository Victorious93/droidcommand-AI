package ai.droidcommand.app.ui.chat

import ai.droidcommand.llm.ProviderType
import ai.droidcommand.llm.routing.InferencePolicy

/** An explanation of a policy option, not a prediction of where a specific request will run. */
internal data class InferenceChoicePreview(val destinations: String, val requestsCloudConfirmation: Boolean)

internal fun inferenceChoicePreview(policy: InferencePolicy): InferenceChoicePreview {
    if (!policy.routed) return InferenceChoicePreview("Selected model; may be cloud", false)
    val destinations = policy.order.joinToString(" → ") {
        when (it) {
            ProviderType.LOCAL -> "This phone"
            ProviderType.SELF_HOSTED -> "Your PC"
            ProviderType.CLOUD -> "Cloud provider"
        }
    }
    return InferenceChoicePreview(destinations, ProviderType.CLOUD in policy.order)
}

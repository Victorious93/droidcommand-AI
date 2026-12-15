package ai.droidcommand.app.checkins

import ai.droidcommand.agent.InMemoryConversationStore
import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.checkins.CheckInAsk
import ai.droidcommand.checkins.CheckInLlmOutcome
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.llm.factory.ChatResult
import ai.droidcommand.llm.factory.ChatSession
import ai.droidcommand.llm.factory.CloudPromptClient
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.routing.PolicyInference
import ai.droidcommand.remote.HttpTransport
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One prompt, one reply, no tools. Routed policies go through [PolicyInference.ask].
 * Under "Use the model I pick" this uses Chat's last on-device model or cloud provider,
 * the same way code assist does. Neither path attaches a tool runner; a model tool-call
 * is recorded as a failure instead of being run.
 */
@Singleton
class CheckInAskImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inference: PolicyInference,
    private val vault: EncryptedSecretsVault,
    private val transport: HttpTransport,
    private val localModels: LocalModelRuntime,
    private val liteRtModels: LiteRtModelRuntime,
) : CheckInAsk {
    override fun complete(prompt: String): CheckInLlmOutcome {
        val result = if (inference.policy().routed) {
            inference.ask(FEATURE, prompt)
        } else {
            manual(prompt)
        }
        return map(result)
    }

    private fun manual(prompt: String): ChatResult {
        val prefs = context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE)
        val localId = prefs.getString(KEY_LOCAL_MODEL, null)?.takeIf { it.isNotBlank() }
        if (localId != null) {
            localModels.list()
            val session = ChatSession(
                vault,
                InMemoryConversationStore(),
                transport = transport,
                local = localModels.resources,
                liteRt = liteRtModels.resources,
            )
            return try {
                session.sendOnDevice(localId, prompt)
            } finally {
                session.close()
            }
        }
        val spec = CloudProviderCatalog.byId(prefs.getString(KEY_PROVIDER, null).orEmpty())
            ?: CloudProviderCatalog.all.first()
        val model = prefs.getString("model.${spec.id}", null) ?: spec.defaultModel
        return CloudPromptClient(vault, transport).ask(spec, model, prompt)
    }

    private fun map(result: ChatResult): CheckInLlmOutcome = when (result) {
        is ChatResult.Reply -> CheckInLlmOutcome.Text(result.text)
        is ChatResult.Failure -> {
            val message = result.message
            if (notConfigured(message)) CheckInLlmOutcome.NotConfigured(message) else CheckInLlmOutcome.Failed(message)
        }
    }

    private fun notConfigured(message: String): Boolean {
        val lower = message.lowercase()
        return "no api key" in lower ||
            "was not sent anywhere" in lower ||
            "no on-device model" in lower ||
            "not ready" in lower ||
            "add one in settings" in lower
    }

    private companion object {
        const val FEATURE = "Scheduled check-in"
        const val CHAT_PREFS = "chat_prefs"
        const val KEY_PROVIDER = "provider"
        const val KEY_LOCAL_MODEL = "local_model_id"
    }
}

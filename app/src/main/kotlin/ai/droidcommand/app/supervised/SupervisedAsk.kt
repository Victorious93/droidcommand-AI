package ai.droidcommand.app.supervised

import ai.droidcommand.agent.InMemoryConversationStore
import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.llm.ModelInputGuard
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

sealed class SupervisedAskResult {
    data class Text(val reply: String) : SupervisedAskResult()
    data class Failed(val message: String) : SupervisedAskResult()
}

/**
 * One prompt, one reply, no tools. Same routing as scheduled check-ins.
 * A model tool-call is a failure, not something this feature runs.
 *
 * Chat's selected on-device file is used as-is: a `.gguf` through llama.cpp, a `.litertlm` through
 * LiteRT-LM when Faster engine is on. The Faster engine switch off with a `.litertlm` selected is a
 * clear failure, never a silent GGUF or cloud fallback.
 */
@Singleton
class SupervisedAsk @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inference: PolicyInference,
    private val vault: EncryptedSecretsVault,
    private val transport: HttpTransport,
    private val localModels: LocalModelRuntime,
    private val liteRtModels: LiteRtModelRuntime,
) {
    fun complete(prompt: String): SupervisedAskResult {
        val safe = ModelInputGuard.protectText(prompt)
        val result = if (inference.policy().routed) {
            inference.ask(FEATURE, safe)
        } else {
            manual(safe)
        }
        return when (result) {
            is ChatResult.Reply -> SupervisedAskResult.Text(result.text)
            is ChatResult.Failure -> SupervisedAskResult.Failed(result.message)
        }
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

    private companion object {
        const val FEATURE = "Supervised phone control"
        const val CHAT_PREFS = "chat_prefs"
        const val KEY_PROVIDER = "provider"
        const val KEY_LOCAL_MODEL = "local_model_id"
    }
}

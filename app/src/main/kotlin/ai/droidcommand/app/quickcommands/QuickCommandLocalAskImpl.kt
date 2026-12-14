package ai.droidcommand.app.quickcommands

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.Role
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.quickcommands.QuickCommandLocalAsk
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Layer 2: the GGUF model already loaded for Chat, asked for JSON only.
 * Never uses ChatSession, a cloud key, or a PC host. LiteRT-LM can later
 * implement [QuickCommandLocalAsk] the same way once that engine lands.
 */
@Singleton
class QuickCommandLocalAskImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localModels: LocalModelRuntime,
) : QuickCommandLocalAsk {
    override fun available(): Boolean {
        val id = selectedLocalId() ?: return false
        return localModels.list().any { it.id == id }
    }

    override fun ask(system: String, user: String): String? {
        val id = selectedLocalId() ?: return null
        localModels.list()
        val pool = localModels.resources.pool ?: return null
        val response = pool.provider(id).complete(
            LlmRequest(
                systemPrompt = system,
                messages = listOf(Message(Role.USER, user)),
                maxOutputTokens = 96,
            ),
        )
        return when (response) {
            is LlmResponse.Text -> response.content
            is LlmResponse.Error -> null
            is LlmResponse.ToolCall -> null
        }
    }

    private fun selectedLocalId(): String? =
        context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCAL_MODEL, null)
            ?.takeIf { it.isNotBlank() }

    private companion object {
        const val CHAT_PREFS = "chat_prefs"
        const val KEY_LOCAL_MODEL = "local_model_id"
    }
}

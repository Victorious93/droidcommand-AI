package ai.droidcommand.app.litert

import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtBackendKindCodec
import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The owner's CPU/GPU/NPU pick for the faster engine. Default CPU. Not a network setting. */
@Singleton
class LiteRtSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun backend(): LiteRtBackendKind = LiteRtBackendKindCodec.parse(prefs.getString(KEY_BACKEND, null))

    fun setBackend(kind: LiteRtBackendKind) {
        prefs.edit { putString(KEY_BACKEND, kind.name) }
    }

    companion object {
        private const val PREFS = "litert_engine"
        private const val KEY_BACKEND = "backend"
    }
}

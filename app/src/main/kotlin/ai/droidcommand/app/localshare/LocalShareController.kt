package ai.droidcommand.app.localshare

import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.llm.litert.OnDeviceEnginePick
import ai.droidcommand.llm.litert.OnDeviceEngineSelection
import ai.droidcommand.localapi.FileLocalShareSettingsStore
import ai.droidcommand.localapi.JsonFileLocalShareReceiptStore
import ai.droidcommand.localapi.LiteRtShareCompleter
import ai.droidcommand.localapi.LocalModelShareCompleter
import ai.droidcommand.localapi.LocalShareCompleter
import ai.droidcommand.localapi.LocalShareCompletion
import ai.droidcommand.localapi.LocalShareCreatedToken
import ai.droidcommand.localapi.LocalShareHandler
import ai.droidcommand.localapi.LocalShareModel
import ai.droidcommand.localapi.LocalShareReceipt
import ai.droidcommand.localapi.LocalShareServer
import ai.droidcommand.localapi.LocalShareSettingsStore
import ai.droidcommand.localapi.LocalShareTokenRecord
import ai.droidcommand.localapi.LocalShareTokenStore
import ai.droidcommand.localapi.LocalShareTurn
import ai.droidcommand.localapi.OnDeviceShareCompleter
import ai.droidcommand.security.JsonFileAuditLog
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class LocalShareUiState(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val baseUrl: String? = null,
    val port: Int = 0,
    val tokens: List<LocalShareTokenRecord> = emptyList(),
    val receipts: List<LocalShareReceipt> = emptyList(),
    val lastCreated: LocalShareCreatedToken? = null,
    val error: String? = null,
)

/**
 * Owns the on-phone model server: the Advanced switch, per-app keys, and the visible
 * foreground service. Independent of remote control (`externalControlEnabled`) and of UI actions.
 */
@Singleton
class LocalShareController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: LocalShareSettingsStore,
    private val tokens: LocalShareTokenStore,
    private val receipts: JsonFileLocalShareReceiptStore,
    private val audit: JsonFileAuditLog,
    private val localModels: LocalModelRuntime,
    private val liteRt: LiteRtModelRuntime,
) {
    private val lock = Any()
    private var server: LocalShareServer? = null
    private var lastCreated: LocalShareCreatedToken? = null
    private var lastError: String? = null
    private val _state = MutableStateFlow(LocalShareUiState())
    val state: StateFlow<LocalShareUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _state.value = snapshot()
    }

    fun shouldRun(): Boolean = settings.load().enabled

    fun setEnabled(enabled: Boolean) {
        val current = settings.load()
        settings.save(current.copy(enabled = enabled))
        if (enabled) startService() else stopServing()
        refresh()
    }

    fun setPort(port: Int) {
        val current = settings.load()
        settings.save(current.copy(port = port))
        if (current.enabled && server != null) {
            stopServing()
            startService()
        }
        refresh()
    }

    fun createToken(appName: String): LocalShareCreatedToken {
        val created = tokens.create(appName)
        lastCreated = created
        refresh()
        return created
    }

    fun clearLastCreated() {
        lastCreated = null
        refresh()
    }

    fun revokeToken(id: String) {
        tokens.revoke(id)
        refresh()
    }

    /**
     * Settings backup import. Sharing is forced off and tokens are not in the file, so they
     * cannot come back.
     */
    fun restoreFromBackup(text: String) {
        if (settings is FileLocalShareSettingsStore) {
            settings.restoreFromBackup(text)
        } else {
            settings.save(FileLocalShareSettingsStore.decodeForRestore(text))
        }
        stopServing()
        refresh()
    }

    fun resumeIfEnabled() {
        if (settings.load().enabled) startService()
    }

    fun startServing(): String? = synchronized(lock) {
        if (!settings.load().enabled) {
            stopLocked()
            return null
        }
        if (server != null) return server?.baseUrl()
        return try {
            runCatching { localModels.list() }
            runCatching { liteRt.list() }
            val selectedId = {
                context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LOCAL_MODEL, null)
                    ?.takeIf { it.isNotBlank() }
            }
            val pool = localModels.resources.pool
            val gguf: LocalShareCompleter = if (pool != null) {
                LocalModelShareCompleter(pool, localModels.repository, selectedId)
            } else {
                EmptyShareCompleter
            }
            val completer = OnDeviceShareCompleter(
                gguf = gguf,
                liteRt = LiteRtShareCompleter(liteRt.resources, selectedId),
                pick = { onDevicePick(selectedId(), pool?.residentId()) },
            )
            val handler = LocalShareHandler(
                settings = settings,
                tokens = tokens,
                completer = completer,
                audit = audit,
                receipts = receipts,
            )
            val next = LocalShareServer(handler, requestedPort = settings.load().port)
            next.start()
            server = next
            lastError = null
            next.baseUrl()
        } catch (e: Exception) {
            stopLocked()
            lastError = e.message ?: "The on-phone model server could not start."
            settings.save(settings.load().copy(enabled = false))
            refresh()
            null
        }
    }

    fun stopServing() {
        synchronized(lock) { stopLocked() }
        context.stopService(Intent(context, LocalShareService::class.java))
        refresh()
    }

    /** The service is going away; do not call [stopService] from here. */
    fun onServiceDestroyed() {
        synchronized(lock) { stopLocked() }
        refresh()
    }

    private fun stopLocked() {
        runCatching { server?.stop() }
        server = null
    }

    private fun startService() {
        ContextCompat.startForegroundService(context, Intent(context, LocalShareService::class.java))
    }

    private fun snapshot(): LocalShareUiState {
        val cfg = settings.load()
        val running = server != null
        return LocalShareUiState(
            enabled = cfg.enabled,
            running = running,
            baseUrl = server?.baseUrl(),
            port = if (running) server?.boundPort ?: cfg.port else cfg.port,
            tokens = tokens.list(),
            receipts = receipts.all().takeLast(20).reversed(),
            lastCreated = lastCreated,
            error = lastError,
        )
    }

    private fun onDevicePick(selectedId: String?, residentId: String?): OnDeviceEnginePick {
        val ggufIds = buildSet {
            runCatching { localModels.list().map { it.id } }.getOrDefault(emptyList()).forEach { add(it) }
            residentId?.let { add(it) }
        }
        val liteRtIds = runCatching { liteRt.list().map { it.id }.toSet() }.getOrDefault(emptySet())
        val decided = OnDeviceEngineSelection.decide(
            selectedId,
            ggufIds,
            liteRtIds,
            liteRt.resources.enabled(),
        )
        return when (decided) {
            is OnDeviceEnginePick.None, is OnDeviceEnginePick.Missing ->
                if (residentId != null) OnDeviceEnginePick.Gguf(residentId) else decided
            else -> decided
        }
    }

    companion object {
        private const val CHAT_PREFS = "chat_prefs"
        private const val KEY_LOCAL_MODEL = "local_model_id"
    }
}

private object EmptyShareCompleter : LocalShareCompleter {
    override fun loadedModel(): LocalShareModel? = null

    override fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean,
        onDelta: (String) -> Unit,
    ): LocalShareCompletion = LocalShareCompletion.NoModel
}

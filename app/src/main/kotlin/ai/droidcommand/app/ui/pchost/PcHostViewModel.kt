package ai.droidcommand.app.ui.pchost

import ai.droidcommand.app.ui.settings.KeyStatus
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.config.SecretState
import ai.droidcommand.config.SecretStorageException
import ai.droidcommand.llm.pchost.AuthorizedPcSession
import ai.droidcommand.llm.pchost.PcCheckFact
import ai.droidcommand.llm.pchost.PcCheckState
import ai.droidcommand.llm.pchost.PcHostAddress
import ai.droidcommand.llm.pchost.PcHostAddressParse
import ai.droidcommand.llm.pchost.PcHostCheckReport
import ai.droidcommand.llm.pchost.PcHostClient
import ai.droidcommand.llm.pchost.PcHostCopy
import ai.droidcommand.llm.pchost.PcHostDiagnostics
import ai.droidcommand.llm.pchost.PcHostEndpoint
import ai.droidcommand.llm.pchost.PcHostKind
import ai.droidcommand.llm.pchost.PcHostModel
import ai.droidcommand.llm.pchost.PcHostModels
import ai.droidcommand.llm.pchost.PcHostProbe
import ai.droidcommand.llm.pchost.PcHostSessionDirectory
import ai.droidcommand.llm.pchost.PcHostSettingsStore
import ai.droidcommand.llm.pchost.PcHostToolCheck
import ai.droidcommand.llm.pchost.PcHostToolNotices
import ai.droidcommand.llm.pchost.PcModelLocation
import ai.droidcommand.llm.pchost.PcToolSupport
import ai.droidcommand.llm.pchost.TalkToPcPin
import ai.droidcommand.llm.pchost.TalkToPcSecureCheck
import ai.droidcommand.llm.pchost.TalkToPcTlsTrust
import ai.droidcommand.remote.HttpTransport
import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One server card on the PC-hosted models screen. */
data class PcHostCard(
    val kind: PcHostKind,
    /** The saved, normalised address; null until one is saved. */
    val address: String? = null,
    val addressError: String? = null,
    /** Shown while the saved address uses plain HTTP. */
    val warning: String? = null,
    val keyStatus: KeyStatus = KeyStatus.NOT_SET,
    val testing: Boolean = false,
    /** Outcome of the last test. [testOk] null means not tested since the screen opened. */
    val testOk: Boolean? = null,
    val testMessage: String? = null,
    /** Models the server listed at the last successful test. */
    val models: List<PcHostModel> = emptyList(),
    val model: String = "",
    val modelLocation: String? = null,
    /** True while AI Chat sends its messages to this server. */
    val usedByChat: Boolean = false,
    /** One line on whether a helper bot's tools are offered to [model]; null until a model is chosen. */
    val toolStatus: String? = null,
    /** What the last tool-support check rested on, in the server's terms; null when none ran since the screen opened. */
    val toolDetail: String? = null,
    val toolsForced: Boolean = false,
    val checkingTools: Boolean = false,
    /** Talk to PC facts. Unchecked stays unknown. Hidden while the switch is off. */
    val check: PcHostCheckReport = PcHostCheckReport.unknown(),
    /** Owner-approved PC public-key pin (hex). Not a password. */
    val pin: String = "",
    val pinError: String? = null,
)

/** Read-only Talk to PC sessions and the owner switch. Opening a session never sends a turn. */
data class TalkToPcUi(
    val enabled: Boolean = false,
    val sessions: List<AuthorizedPcSession> = emptyList(),
    val inspected: AuthorizedPcSession? = null,
)

/**
 * Compiles; never run on a device. Addresses, the probe, its wording and the store are JVM-tested in
 * `core-llm-factory` (`ai.droidcommand.llm.pchost`); this class only owns screen state and threading.
 * An API key is never read back into the screen, only its status.
 */
@HiltViewModel
class PcHostViewModel @Inject constructor(
    private val store: PcHostSettingsStore,
    private val vault: EncryptedSecretsVault,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val sessions: PcHostSessionDirectory,
    transport: HttpTransport,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val prefs = context.getSharedPreferences(PcHostChoice.CHAT_PREFS, Context.MODE_PRIVATE)
    private val client = PcHostClient(transport)
    private val secureCheck = TalkToPcSecureCheck(client, TalkToPcTlsTrust.platformVerifier())
    private val tests = HashMap<PcHostKind, Job>()

    private val mutableCards = MutableStateFlow(PcHostKind.entries.map { PcHostCard(it, keyStatus = keyStatus(it)) })
    val cards: StateFlow<List<PcHostCard>> = mutableCards.asStateFlow()
    private val mutableTalk = MutableStateFlow(TalkToPcUi())
    val talkToPc: StateFlow<TalkToPcUi> = mutableTalk.asStateFlow()

    init {
        // The store is a file: read it off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            PcHostKind.entries.forEach(::reload)
            refreshTalkToPc()
        }
    }

    /** Saves [input] as this kind's address and asks the server for its models. A rejected address changes nothing. */
    fun saveAndTest(kind: PcHostKind, input: String) {
        val address = when (val parsed = PcHostAddress.parse(kind, input)) {
            is PcHostAddressParse.Rejected -> return update(kind) { it.copy(addressError = parsed.reason) }
            is PcHostAddressParse.Ok -> parsed.address
        }
        tests[kind]?.cancel()
        val hostChanged = cards.value.firstOrNull { it.kind == kind }?.address != address.base
        update(kind) {
            it.copy(
                addressError = null,
                testing = true,
                testOk = null,
                testMessage = "Asking ${address.base}…",
                check = if (hostChanged) PcHostCheckReport.unknown(address.base) else it.check,
            )
        }
        tests[kind] = viewModelScope.launch(Dispatchers.IO) {
            val before = store.load(kind)
            val cardPin = TalkToPcPin.normalize(cards.value.firstOrNull { it.kind == kind }?.pin.orEmpty()).orEmpty()
            // A different server does not keep the model picked on the old one.
            val saved = (if (before?.address == address.base) before else PcHostEndpoint(address.base))
                .copy(peerSpkiSha256 = cardPin.ifBlank { before?.takeIf { it.address == address.base }?.peerSpkiSha256.orEmpty() })
            store.save(kind, saved)
            reload(kind)
            val key = runCatching { vault.getSecret(kind.secretId) }.getOrNull()
            val pin = store.load(kind)?.peerSpkiSha256
            if (talkToPcOn()) {
                val report = runCatching {
                    secureCheck.check(
                        talkToPcEnabled = true,
                        kind = kind,
                        address = address,
                        chosenModel = saved.model,
                        key = key,
                        expectedSpkiSha256 = pin,
                    )
                }.getOrElse {
                    PcHostCheckReport.unknown(address.base, saved.model).copy(
                        reachability = PcCheckFact(
                            PcCheckState.FAILED,
                            "This PC: the test could not run: ${it.message ?: it.javaClass.simpleName}",
                        ),
                    )
                }
                sessions.recordFromCheck(report, System.currentTimeMillis())
                refreshTalkToPc()
                val listedOk = report.authorization.state == PcCheckState.OK
                update(kind) { card ->
                    card.copy(
                        testing = false,
                        testOk = listedOk && report.certificate.state == PcCheckState.OK,
                        testMessage = talkTestMessage(kind, report),
                        models = report.listed,
                        check = report,
                    )
                }
                return@launch
            }
            val probe = runCatching { client.probe(kind, address, key) }
                .getOrElse { PcHostProbe.Failed(ai.droidcommand.llm.pchost.PcHostProblem.SERVER_ERROR, "The test could not run: ${it.message ?: it.javaClass.simpleName}") }
            val report = PcHostDiagnostics.fromProbe(address.base, saved.model, probe)
            update(kind) { card ->
                when (probe) {
                    is PcHostProbe.Reachable -> card.copy(
                        testing = false,
                        testOk = true,
                        testMessage = PcHostCopy.reachable(kind, probe.serverVersion, probe.models, saved.model),
                        models = probe.models,
                        check = report,
                    )
                    is PcHostProbe.Failed -> card.copy(
                        testing = false,
                        testOk = false,
                        testMessage = probe.message,
                        check = report,
                    )
                }
            }
        }
    }

    fun cancelTest(kind: PcHostKind) {
        tests.remove(kind)?.cancel()
        update(kind) { it.copy(testing = false, testMessage = "Test cancelled.") }
    }

    /** Picks a model the server listed. Its location (on the PC or cloud-backed) is saved with it. */
    fun pickModel(kind: PcHostKind, model: PcHostModel) = saveModel(kind, model.id, model.location, model.upstream)

    /** For a server that lists no models: the name is used as typed, and where it runs is unknown. */
    fun typeModel(kind: PcHostKind, name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) saveModel(kind, trimmed, PcModelLocation.UNKNOWN, null)
    }

    private fun saveModel(kind: PcHostKind, model: String, location: PcModelLocation, upstream: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = store.load(kind) ?: return@launch
            // What was learned about tools, and the owner's override, belonged to the previous model.
            val changed = saved.model != model
            store.save(
                kind,
                saved.copy(
                    model = model,
                    location = location,
                    upstream = upstream,
                    toolSupport = if (changed) PcToolSupport.UNKNOWN else saved.toolSupport,
                    toolsForced = if (changed) false else saved.toolsForced,
                ),
            )
            if (changed) {
                val next = cards.value.first { it.kind == kind }.check.withChosenModel(model)
                update(kind) { card -> card.copy(toolDetail = null, check = next) }
                if (talkToPcOn()) {
                    sessions.recordFromCheck(next, System.currentTimeMillis())
                    refreshTalkToPc()
                }
            }
            reload(kind)
            if (changed) askToolSupport(kind)
        }
    }

    /**
     * Asks the server whether the chosen model can call tools ([PcHostClient.toolSupport]: metadata only, nothing is
     * generated) and saves the answer with the model. Listing a model is not evidence of this, so it is asked separately.
     */
    fun checkTools(kind: PcHostKind) {
        viewModelScope.launch(Dispatchers.IO) { askToolSupport(kind) }
    }

    private fun askToolSupport(kind: PcHostKind) {
        val saved = runCatching { store.load(kind) }.getOrNull() ?: return
        val target = saved.target(kind) ?: return
        update(kind) { it.copy(checkingTools = true) }
        val key = runCatching { vault.getSecret(kind.secretId) }.getOrNull()
        val check = runCatching { client.toolSupport(kind, target.address, target.model, key) }
            .getOrElse { PcHostToolCheck(PcToolSupport.UNKNOWN, "The check could not run: ${it.message ?: it.javaClass.simpleName}") }
        // Saved only if the same server and model are still the chosen ones.
        val now = runCatching { store.load(kind) }.getOrNull()
        if (now != null && now.address == saved.address && now.model == saved.model) {
            store.save(kind, now.copy(toolSupport = check.support))
            update(kind) { it.copy(toolDetail = check.detail) }
        }
        update(kind) { it.copy(checkingTools = false) }
        reload(kind)
    }

    /** The owner's own switch for a server that cannot report tool support (or reports none): offer tools anyway. */
    fun setToolsForced(kind: PcHostKind, forced: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = store.load(kind) ?: return@launch
            store.save(kind, saved.copy(toolsForced = forced))
            reload(kind)
        }
    }

    /** Makes AI Chat send its messages to this server. The on-device choice is cleared; the cloud provider is kept for later. */
    fun useInChat(kind: PcHostKind) {
        prefs.edit {
            putString(PcHostChoice.KEY_PC_HOST, kind.id)
            remove(PcHostChoice.KEY_LOCAL_MODEL)
        }
        PcHostKind.entries.forEach { k -> update(k) { it.copy(usedByChat = k == kind) } }
    }

    fun stopUsingInChat(kind: PcHostKind) {
        if (prefs.getString(PcHostChoice.KEY_PC_HOST, null) == kind.id) prefs.edit { remove(PcHostChoice.KEY_PC_HOST) }
        update(kind) { it.copy(usedByChat = false) }
    }

    /** Removes the saved address and model. The key, if any, is removed separately. */
    fun forget(kind: PcHostKind) {
        tests.remove(kind)?.cancel()
        stopUsingInChat(kind)
        viewModelScope.launch(Dispatchers.IO) {
            val host = store.load(kind)?.address
            store.save(kind, null)
            if (host != null) sessions.revokeHost(host)
            update(kind) { PcHostCard(kind, keyStatus = keyStatus(kind), check = PcHostCheckReport.unknown()) }
            refreshTalkToPc()
        }
    }

    fun saveKey(kind: PcHostKind, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        try {
            vault.putSecret(kind.secretId, trimmed)
        } catch (_: SecretStorageException) {
            return update(kind) { it.copy(keyStatus = KeyStatus.STORAGE_ERROR) }
        }
        update(kind) { it.copy(keyStatus = keyStatus(kind)) }
    }

    /** Saves an owner-approved public-key pin. Not a password. Invalid input is refused, not stored. */
    fun savePin(kind: PcHostKind, raw: String) {
        val pin = TalkToPcPin.normalize(raw)
        if (raw.isNotBlank() && pin == null) {
            update(kind) {
                it.copy(pinError = "Enter the 64-character SHA-256 public-key pin, or leave this blank.")
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = store.load(kind)
            if (saved != null) store.save(kind, saved.copy(peerSpkiSha256 = pin.orEmpty()))
            update(kind) {
                it.copy(
                    pin = pin.orEmpty(),
                    pinError = null,
                    check = PcHostCheckReport.unknown(it.address.orEmpty(), it.model),
                )
            }
        }
    }

    fun clearPin(kind: PcHostKind) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = store.load(kind) ?: return@launch
            store.save(kind, saved.copy(peerSpkiSha256 = ""))
            update(kind) {
                it.copy(pin = "", pinError = null, check = PcHostCheckReport.unknown(saved.address, saved.model))
            }
        }
    }

    fun clearKey(kind: PcHostKind) {
        try {
            vault.revokeSecret(kind.secretId)
        } catch (_: SecretStorageException) {
            return update(kind) { it.copy(keyStatus = KeyStatus.STORAGE_ERROR) }
        }
        update(kind) { it.copy(keyStatus = keyStatus(kind)) }
        viewModelScope.launch(Dispatchers.IO) {
            val host = store.load(kind)?.address
            if (host != null) sessions.revokeHost(host)
            update(kind) { it.copy(check = PcHostCheckReport.unknown(host.orEmpty(), it.model)) }
            refreshTalkToPc()
        }
    }

    /** Local snapshot only — never starts a job or sends a turn. */
    fun inspectSession(id: String) {
        val snapshot = sessions.inspect(id)
        mutableTalk.update { it.copy(inspected = snapshot) }
    }

    fun closeInspection() {
        mutableTalk.update { it.copy(inspected = null) }
    }

    fun refreshTalkToPc() {
        val on = talkToPcOn()
        val listed = if (on) sessions.list() else emptyList()
        val inspectedId = mutableTalk.value.inspected?.id
        mutableTalk.value = TalkToPcUi(
            enabled = on,
            sessions = listed,
            inspected = inspectedId?.let { sessions.inspect(it) }.takeIf { on },
        )
        if (!on) {
            PcHostKind.entries.forEach { kind ->
                update(kind) { card -> card.copy(check = PcHostCheckReport.unknown(card.address.orEmpty(), card.model)) }
            }
        }
    }

    private fun talkToPcOn(): Boolean = runCatching { capabilities.load().talkToPcEnabled }.getOrDefault(false)

    private fun reload(kind: PcHostKind) {
        val saved = runCatching { store.load(kind) }.getOrNull()
        val parsed = saved?.let { (PcHostAddress.parse(kind, it.address) as? PcHostAddressParse.Ok)?.address }
        val active = prefs.getString(PcHostChoice.KEY_PC_HOST, null) == kind.id
        update(kind) {
            it.copy(
                address = saved?.address,
                warning = parsed?.warning,
                model = saved?.model.orEmpty(),
                modelLocation = saved?.takeIf { s -> s.model.isNotBlank() }?.let { s -> PcHostModels.locationLabel(s.location, s.upstream) },
                usedByChat = active,
                toolStatus = saved?.takeIf { s -> s.model.isNotBlank() }?.let { s -> PcHostToolNotices.status(s.toolSupport, s.toolsForced) },
                toolsForced = saved?.toolsForced == true,
                pin = saved?.peerSpkiSha256.orEmpty(),
            )
        }
    }

    private fun talkTestMessage(kind: PcHostKind, report: PcHostCheckReport): String {
        if (report.certificate.state == PcCheckState.FAILED) return report.certificate.message
        if (report.reachability.state == PcCheckState.FAILED) return report.reachability.message
        if (report.authorization.state == PcCheckState.FAILED) return report.authorization.message
        if (report.authorization.state == PcCheckState.OK) {
            return PcHostCopy.reachable(kind, null, report.listed, report.chosenModel)
        }
        return listOf(report.reachability.message, report.certificate.message, report.authorization.message)
            .joinToString(" ")
    }

    private fun update(kind: PcHostKind, change: (PcHostCard) -> PcHostCard) =
        mutableCards.update { cards -> cards.map { if (it.kind == kind) change(it) else it } }

    private fun keyStatus(kind: PcHostKind): KeyStatus = when (vault.inspect(kind.secretId)) {
        SecretState.Present -> KeyStatus.SAVED
        SecretState.Absent -> KeyStatus.NOT_SET
        SecretState.Unrecoverable -> KeyStatus.NEEDS_REENTRY
        SecretState.StorageUnavailable -> KeyStatus.STORAGE_ERROR
    }
}

/** The `chat_prefs` entries that say where AI Chat sends a message. Shared so the screens that write them cannot drift. */
object PcHostChoice {
    const val CHAT_PREFS = "chat_prefs"

    /** A [PcHostKind.id] while Chat uses a PC server; absent otherwise. Wins over [KEY_LOCAL_MODEL]; both are never set together. */
    const val KEY_PC_HOST = "pc_host_kind"
    const val KEY_LOCAL_MODEL = "local_model_id"
}

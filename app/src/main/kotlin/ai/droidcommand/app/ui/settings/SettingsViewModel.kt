package ai.droidcommand.app.ui.settings

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.app.brain.BrainRuntime
import ai.droidcommand.app.checkins.CheckInRuntime
import ai.droidcommand.app.litert.LiteRtSettings
import ai.droidcommand.app.mode.EngineModeState
import ai.droidcommand.app.mode.EngineModes
import ai.droidcommand.app.prefs.AdvancedPrefs
import ai.droidcommand.app.prefs.CodingTunnelChoice
import ai.droidcommand.app.quickcommands.QuickCommandRuntime
import ai.droidcommand.app.supervised.DcaAccessibilityService
import ai.droidcommand.app.supervised.agent.PhoneAgentHost
import ai.droidcommand.app.triggers.TriggerRuntime
import ai.droidcommand.app.ui.chat.ToolbarToggle
import ai.droidcommand.checkins.CheckInCoordinator
import ai.droidcommand.config.AssistantCapabilitySettings
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.config.SecretState
import ai.droidcommand.config.SecretStorageException
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.factory.CloudProviderSpec
import ai.droidcommand.llm.factory.SecretSlot
import ai.droidcommand.llm.factory.WebSearchCatalog
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.local.HuggingFaceGgufClient
import ai.droidcommand.security.EmergencyStop
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

enum class KeyStatus { NOT_SET, SAVED, NEEDS_REENTRY, STORAGE_ERROR }

// Compiles; untested. A saved key is never read back into the UI; the screen only
// shows its status, so the plaintext never re-enters Compose state after the user types it.
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val vault: EncryptedSecretsVault,
    private val advanced: AdvancedPrefs,
    private val modes: EngineModes,
    private val brain: BrainRuntime,
    private val capabilityStore: AssistantCapabilitySettingsStore,
    private val checkIns: CheckInRuntime,
    private val quickCommands: QuickCommandRuntime,
    private val triggers: TriggerRuntime,
    private val liteRtSettings: LiteRtSettings,
    private val phoneAgent: PhoneAgentHost,
    private val emergencyStop: EmergencyStop,
) : ViewModel() {
    val modeState: StateFlow<EngineModeState> = modes.state
    private val mutableStatus = MutableStateFlow(CloudProviderCatalog.all.associateWith { statusOf(it.secretId) })
    val status: StateFlow<Map<CloudProviderSpec, KeyStatus>> = mutableStatus.asStateFlow()

    private val mutableSearchStatus = MutableStateFlow(WebSearchCatalog.all.associateWith { statusOf(it.secretId) })
    val searchStatus: StateFlow<Map<SecretSlot, KeyStatus>> = mutableSearchStatus.asStateFlow()

    private val mutableHfStatus = MutableStateFlow(statusOf(HuggingFaceGgufClient.SECRET_ID))
    val hfStatus: StateFlow<KeyStatus> = mutableHfStatus.asStateFlow()

    private val mutableToolbar = MutableStateFlow(advanced.toolbarToggles())
    val toolbarToggles: StateFlow<Set<ToolbarToggle>> = mutableToolbar.asStateFlow()

    private val mutablePublicLimit = MutableStateFlow(advanced.publicClipLimit())
    val publicClipLimit: StateFlow<Int> = mutablePublicLimit.asStateFlow()

    private val mutableCodingTunnel = MutableStateFlow(advanced.codingTunnel())
    val codingTunnel: StateFlow<CodingTunnelChoice> = mutableCodingTunnel.asStateFlow()

    private val mutableCapabilities = MutableStateFlow(capabilityStore.load().copy(brainEnabled = brain.enabled()))
    val capabilities: StateFlow<AssistantCapabilitySettings> = mutableCapabilities.asStateFlow()

    private val mutableAskCheckInNotifications = MutableStateFlow(false)
    val askCheckInNotifications: StateFlow<Boolean> = mutableAskCheckInNotifications.asStateFlow()

    private val mutableCheckInNotice = MutableStateFlow<String?>(null)
    val checkInNotice: StateFlow<String?> = mutableCheckInNotice.asStateFlow()

    private val mutableLiteRtBackend = MutableStateFlow(liteRtSettings.backend())
    val liteRtBackend: StateFlow<LiteRtBackendKind> = mutableLiteRtBackend.asStateFlow()

    fun setBrainEnabled(enabled: Boolean) {
        brain.setEnabled(enabled)
        refreshCapabilities()
    }

    fun setBotMakerEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(botMakerEnabled = enabled))
        refreshCapabilities()
    }

    fun setSkillScriptsEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(skillScriptsEnabled = enabled))
        refreshCapabilities()
    }

    fun setSkillFileImportEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(skillFileImportEnabled = enabled))
        refreshCapabilities()
    }

    fun setGeneratedUiEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(generatedUiEnabled = enabled))
        refreshCapabilities()
    }

    fun setModelShelfEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(modelShelfEnabled = enabled))
        refreshCapabilities()
    }

    fun setFasterEngineEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(fasterEngineEnabled = enabled))
        refreshCapabilities()
    }

    fun setLiteRtBackend(kind: LiteRtBackendKind) {
        liteRtSettings.setBackend(kind)
        mutableLiteRtBackend.value = kind
    }

    fun setScheduledCheckInsEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(scheduledCheckInsEnabled = enabled))
        checkIns.applyMaster(enabled)
        mutableAskCheckInNotifications.value = enabled
        if (!enabled) mutableCheckInNotice.value = null
        refreshCapabilities()
    }

    fun setQuickOfflineCommandsEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(quickOfflineCommandsEnabled = enabled))
        quickCommands.applyMaster(enabled)
        refreshCapabilities()
    }

    fun setSupervisedPhoneControlEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(supervisedPhoneControlEnabled = enabled))
        phoneAgent.sync()
        refreshCapabilities()
    }

    fun setAgentPhoneControlEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(agentPhoneControlEnabled = enabled))
        phoneAgent.sync()
        refreshCapabilities()
    }

    fun setDockModeEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(dockModeEnabled = enabled))
        phoneAgent.sync()
        refreshCapabilities()
    }

    fun setTrustedAutonomyEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(trustedAutonomyEnabled = enabled))
        refreshCapabilities()
    }

    fun setRecordAndReplayEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(recordAndReplayEnabled = enabled))
        refreshCapabilities()
    }

    fun setVoiceFastPathEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(voiceFastPathEnabled = enabled))
        refreshCapabilities()
    }

    fun setEventTriggersEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(eventTriggersEnabled = enabled))
        triggers.applyMaster(enabled)
        refreshCapabilities()
    }

    fun setCloudBackupProviderEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(cloudBackupProviderEnabled = enabled))
        refreshCapabilities()
    }

    fun setTalkToPcEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(talkToPcEnabled = enabled))
        refreshCapabilities()
    }

    fun setShowFoldedThinkingEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(showFoldedThinkingEnabled = enabled))
        refreshCapabilities()
    }

    fun setFasterEngineToolsEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(fasterEngineToolsEnabled = enabled))
        refreshCapabilities()
    }

    fun setEmergencyStopGestureEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(emergencyStopGestureEnabled = enabled))
        DcaAccessibilityService.applyGestureSwitch(enabled)
        DcaAccessibilityService.refreshKeyCapture(emergencyStop, capabilityStore)
        refreshCapabilities()
    }

    fun setCustomAssistantsEnabled(enabled: Boolean) {
        capabilityStore.save(capabilityStore.load().copy(customAssistantsEnabled = enabled))
        refreshCapabilities()
    }

    fun onCheckInNotificationPermission(granted: Boolean) {
        mutableAskCheckInNotifications.value = false
        mutableCheckInNotice.value = if (granted) null else CheckInCoordinator.NOTIFICATIONS_OFF_NOTICE
    }

    fun reloadCapabilities() {
        refreshCapabilities()
    }

    private fun refreshCapabilities() {
        mutableCapabilities.value = capabilityStore.load().copy(brainEnabled = brain.enabled())
    }

    fun setToolbarToggle(toggle: ToolbarToggle, visible: Boolean) {
        advanced.setToolbarToggle(toggle, visible)
        mutableToolbar.value = advanced.toolbarToggles()
    }

    fun setPublicClipLimit(limit: Int) {
        advanced.setPublicClipLimit(limit)
        mutablePublicLimit.value = advanced.publicClipLimit()
    }

    fun setCodingTunnel(choice: CodingTunnelChoice) {
        advanced.setCodingTunnel(choice)
        mutableCodingTunnel.value = advanced.codingTunnel()
    }

    fun renameMode(mode: AgentMode, raw: String) = modes.rename(mode, raw)

    fun resetModeLabels() = modes.resetLabels()

    fun saveSearchKey(slot: SecretSlot, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        try {
            vault.putSecret(slot.secretId, trimmed)
        } catch (_: SecretStorageException) {
            mutableSearchStatus.value = mutableSearchStatus.value + (slot to KeyStatus.STORAGE_ERROR)
            return
        }
        mutableSearchStatus.value = mutableSearchStatus.value + (slot to statusOf(slot.secretId))
    }

    fun clearSearchKey(slot: SecretSlot) {
        try {
            vault.revokeSecret(slot.secretId)
        } catch (_: SecretStorageException) {
            mutableSearchStatus.value = mutableSearchStatus.value + (slot to KeyStatus.STORAGE_ERROR)
            return
        }
        mutableSearchStatus.value = mutableSearchStatus.value + (slot to statusOf(slot.secretId))
    }

    fun saveHuggingFaceToken(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        try {
            vault.putSecret(HuggingFaceGgufClient.SECRET_ID, trimmed)
        } catch (_: SecretStorageException) {
            mutableHfStatus.value = KeyStatus.STORAGE_ERROR
            return
        }
        mutableHfStatus.value = statusOf(HuggingFaceGgufClient.SECRET_ID)
    }

    fun clearHuggingFaceToken() {
        try {
            vault.revokeSecret(HuggingFaceGgufClient.SECRET_ID)
        } catch (_: SecretStorageException) {
            mutableHfStatus.value = KeyStatus.STORAGE_ERROR
            return
        }
        mutableHfStatus.value = statusOf(HuggingFaceGgufClient.SECRET_ID)
    }

    fun save(provider: CloudProviderSpec, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        try {
            vault.putSecret(provider.secretId, trimmed)
        } catch (_: SecretStorageException) {
            mutableStatus.value = mutableStatus.value + (provider to KeyStatus.STORAGE_ERROR)
            return
        }
        refresh(provider)
    }

    fun clear(provider: CloudProviderSpec) {
        try {
            vault.revokeSecret(provider.secretId)
        } catch (_: SecretStorageException) {
            mutableStatus.value = mutableStatus.value + (provider to KeyStatus.STORAGE_ERROR)
            return
        }
        refresh(provider)
    }

    private fun refresh(provider: CloudProviderSpec) {
        mutableStatus.value = mutableStatus.value + (provider to statusOf(provider))
    }

    private fun statusOf(provider: CloudProviderSpec): KeyStatus = statusOf(provider.secretId)

    private fun statusOf(secretId: String): KeyStatus = when (vault.inspect(secretId)) {
        SecretState.Present -> KeyStatus.SAVED
        SecretState.Absent -> KeyStatus.NOT_SET
        SecretState.Unrecoverable -> KeyStatus.NEEDS_REENTRY
        SecretState.StorageUnavailable -> KeyStatus.STORAGE_ERROR
    }
}

package ai.droidcommand.app.settingsbackup

import ai.droidcommand.config.AssistantCapabilitySettings
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.SettingsBackup
import ai.droidcommand.localapi.FileLocalShareSettingsStore
import ai.droidcommand.localapi.LocalShareSettings
import ai.droidcommand.localapi.LocalShareSettingsStore

/**
 * JVM-testable save/restore for the Status and backup settings file.
 * Every feature switch and sharing are forced off; tokens stay in the vault
 * and are never copied.
 */
class SettingsBackupApplier(
    private val capabilities: AssistantCapabilitySettingsStore,
    private val localShare: LocalShareSettingsStore,
) {
    fun export(): SettingsBackup.Export =
        SettingsBackup.encode(
            capabilities.load(),
            FileLocalShareSettingsStore.encode(localShare.load()),
        )

    fun restore(text: String): SettingsBackupApply {
        val previousCapabilities = capabilities.load()
        val previousShare = localShare.load()
        return when (val parsed = SettingsBackup.parse(text)) {
            is SettingsBackup.Parse.Rejected -> SettingsBackupApply.Rejected(parsed.reason)
            is SettingsBackup.Parse.Ready -> {
                capabilities.save(parsed.capabilities)
                val encodedShare = parsed.localShareEncoded
                val share = if (encodedShare != null) {
                    FileLocalShareSettingsStore.decodeForRestore(encodedShare)
                } else {
                    previousShare.copy(enabled = false)
                }
                localShare.save(share)
                SettingsBackupApply.Applied(
                    capabilities = parsed.capabilities,
                    share = share,
                    summary = SettingsBackup.summarize(
                        previousCapabilities,
                        parsed.capabilities,
                        shareWasOn = previousShare.enabled,
                    ),
                )
            }
        }
    }
}

sealed interface SettingsBackupApply {
    data class Applied(
        val capabilities: AssistantCapabilitySettings,
        val share: LocalShareSettings,
        val summary: String,
    ) : SettingsBackupApply

    data class Rejected(val reason: String) : SettingsBackupApply
}

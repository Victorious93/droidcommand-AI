package ai.droidcommand.app.settingsbackup

import ai.droidcommand.config.AssistantCapabilitySettings
import ai.droidcommand.config.InMemoryAssistantCapabilitySettingsStore
import ai.droidcommand.config.SettingsBackup
import ai.droidcommand.localapi.InMemoryLocalShareSettingsStore
import ai.droidcommand.localapi.LocalShareSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsBackupApplierTest {
    @Test
    fun `round-trip export restore forces built-in switches and sharing off`() {
        val capabilities = InMemoryAssistantCapabilitySettingsStore(
            AssistantCapabilitySettings(
                supervisedPhoneControlEnabled = true,
                fasterEngineEnabled = true,
                quickOfflineCommandsEnabled = true,
                modelShelfEnabled = true,
                recordAndReplayEnabled = true,
                customAssistantsEnabled = true,
                brainEnabled = true,
                botMakerEnabled = true,
            ),
        )
        val share = InMemoryLocalShareSettingsStore(LocalShareSettings(enabled = true, port = 9_001))
        val applier = SettingsBackupApplier(capabilities, share)
        val exported = assertIs<SettingsBackup.Export.Ready>(applier.export())
        assertFalse(exported.text.contains("dca_"))
        assertFalse(exported.text.contains("token", ignoreCase = true))
        assertFalse(exported.text.contains("password", ignoreCase = true))
        assertFalse(exported.text.contains("hf_"))
        assertFalse(exported.text.contains("externalControlEnabled"))
        assertFalse(exported.text.contains("allowUiActions"))

        capabilities.save(
            AssistantCapabilitySettings(
                supervisedPhoneControlEnabled = true,
                fasterEngineEnabled = true,
                brainEnabled = false,
            ),
        )
        share.save(LocalShareSettings(enabled = true, port = 80))
        val applied = assertIs<SettingsBackupApply.Applied>(applier.restore(exported.text))
        assertFalse(applied.capabilities.supervisedPhoneControlEnabled)
        assertFalse(applied.capabilities.fasterEngineEnabled)
        assertFalse(applied.capabilities.quickOfflineCommandsEnabled)
        assertFalse(applied.capabilities.modelShelfEnabled)
        assertFalse(applied.capabilities.recordAndReplayEnabled)
        assertFalse(applied.capabilities.customAssistantsEnabled)
        assertTrue(applied.capabilities.brainEnabled)
        assertTrue(applied.capabilities.botMakerEnabled)
        assertFalse(applied.share.enabled)
        assertEquals(9_001, applied.share.port)
        assertFalse(share.load().enabled)
        assertTrue(applied.summary.contains("switched off"))
        assertTrue(applied.summary.contains("Share on-phone model was on and is now off"))
    }

    @Test
    fun `malformed restore is rejected and leaves live settings alone`() {
        val capabilities = InMemoryAssistantCapabilitySettingsStore(
            AssistantCapabilitySettings(brainEnabled = true, fasterEngineEnabled = true),
        )
        val share = InMemoryLocalShareSettingsStore(LocalShareSettings(enabled = true, port = 2048))
        val applier = SettingsBackupApplier(capabilities, share)
        val rejected = assertIs<SettingsBackupApply.Rejected>(applier.restore("{not-json-and-not-settings}"))
        assertTrue(rejected.reason.isNotBlank())
        assertTrue(capabilities.load().brainEnabled)
        assertTrue(capabilities.load().fasterEngineEnabled)
        assertTrue(share.load().enabled)
        assertEquals(2048, share.load().port)
    }

    @Test
    fun `a file that names a Hugging Face token is refused`() {
        val capabilities = InMemoryAssistantCapabilitySettingsStore()
        val share = InMemoryLocalShareSettingsStore()
        val applier = SettingsBackupApplier(capabilities, share)
        val exported = assertIs<SettingsBackup.Export.Ready>(applier.export())
        val poisoned = exported.text.replace(
            "brainEnabled=false",
            "brainEnabled=false\nhuggingface.hub.token=hf_notreal\n",
        )
        val rejected = assertIs<SettingsBackupApply.Rejected>(applier.restore(poisoned))
        assertTrue(rejected.reason.contains("Hugging Face") || rejected.reason.contains("secret"), rejected.reason)
        assertFalse(capabilities.load().brainEnabled)
        assertFalse(share.load().enabled)
    }
}

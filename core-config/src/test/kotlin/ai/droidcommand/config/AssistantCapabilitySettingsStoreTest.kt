package ai.droidcommand.config

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantCapabilitySettingsStoreTest {
    @Test
    fun `in-memory store starts disabled and round-trips an enable`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertEquals(AssistantCapabilitySettings.DISABLED, store.load())
        val enabled = AssistantCapabilitySettings(mcpClientEnabled = true)
        store.save(enabled)
        assertEquals(enabled, store.load())
        assertTrue(store.load().mcpClientEnabled)
        store.save(AssistantCapabilitySettings.DISABLED)
        assertFalse(store.load().mcpClientEnabled)
    }

    @Test
    fun `file store missing file is disabled`() {
        val dir = Files.createTempDirectory("kai-settings")
        val store = FileAssistantCapabilitySettingsStore(dir.resolve("missing.settings"))
        assertEquals(AssistantCapabilitySettings.DISABLED, store.load())
    }

    @Test
    fun `file store survives a fresh instance over the same path`() {
        val file = Files.createTempDirectory("kai-settings").resolve("assistant.settings")
        val first = FileAssistantCapabilitySettingsStore(file)
        first.save(AssistantCapabilitySettings(generatedUiEnabled = true, kaiBuildEnabled = true))
        val second = FileAssistantCapabilitySettingsStore(file)
        val loaded = second.load()
        assertTrue(loaded.generatedUiEnabled)
        assertTrue(loaded.kaiBuildEnabled)
        assertFalse(loaded.mcpClientEnabled)
        assertFalse(loaded.linuxEnvironmentEnabled)
        assertFalse(loaded.mailboxAccessEnabled)
        assertFalse(loaded.brainEnabled)
        val encoded = Files.readString(file)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("api_key"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `corrupt or unrecognized file content fails closed to all-off`() {
        val file = Files.createTempDirectory("kai-settings").resolve("assistant.settings")
        Files.writeString(file, "this is not a settings file \u0000 {\"mcpClientEnabled\":true}")
        val store = FileAssistantCapabilitySettingsStore(file)
        assertEquals(AssistantCapabilitySettings.DISABLED, store.load())
    }

    @Test
    fun `turning a capability off stops reporting it enabled`() {
        val store = InMemoryAssistantCapabilitySettingsStore(
            AssistantCapabilitySettings(backgroundAutomationEnabled = true, smsAccessEnabled = true),
        )
        assertEquals(
            listOf(AssistantCapability.BACKGROUND_AUTOMATION, AssistantCapability.SMS_ACCESS),
            store.load().enabledCapabilities(),
        )
        store.save(store.load().copy(backgroundAutomationEnabled = false))
        assertEquals(listOf(AssistantCapability.SMS_ACCESS), store.load().enabledCapabilities())
    }

    @Test
    fun `restoring a settings backup forces every AssistantCapability off`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings.allEnabled())
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertEquals(AssistantCapability.entries.toList(), live.enabledCapabilities())
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertEquals(AssistantCapabilitySettings.DISABLED, restored)
        for (capability in AssistantCapability.entries) {
            assertFalse(restored.isEnabled(capability), capability.wireName)
        }
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
        assertFalse(encoded.contains("token"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn answer cards on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(generatedUiEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.generatedUiEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.mcpClientEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn skill file import on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(skillFileImportEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.skillFileImportEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.skillFileImportEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn scheduled check-ins on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(scheduledCheckInsEnabled = true, generatedUiEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.scheduledCheckInsEnabled)
        assertTrue(live.generatedUiEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.scheduledCheckInsEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.mcpClientEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn voice fast path on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(voiceFastPathEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.VOICE_FAST_PATH))
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).voiceFastPathEnabled)
        assertFalse(AssistantCapabilitySettings().voiceFastPathEnabled)
    }

    @Test
    fun `browser page control is pairing gated so restore cannot invent a feature switch for it`() {
        assertTrue(AssistantCapability.entries.none { "browser" in it.wireName.lowercase() })
        assertTrue(AssistantCapability.entries.none { "BROWSER" in it.name })
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            "version=1\nexternalControlEnabled=true\nallowUiActions=true\nbrowserPageControlEnabled=true\n",
        )
        assertEquals(AssistantCapabilitySettings.DISABLED, restored)
        for (capability in AssistantCapability.entries) {
            assertFalse(restored.isEnabled(capability), capability.wireName)
        }
    }

    @Test
    fun `restoring a settings backup cannot silently turn event triggers on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(eventTriggersEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).eventTriggersEnabled)
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.EVENT_TRIGGERS))
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).eventTriggersEnabled)
        assertFalse(AssistantCapabilitySettings().eventTriggersEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.eventTriggersEnabled)
    }

    @Test
    fun `restoring a settings backup cannot silently turn the backup cloud provider on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(cloudBackupProviderEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.CLOUD_BACKUP_PROVIDER))
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).cloudBackupProviderEnabled)
        assertFalse(AssistantCapabilitySettings().cloudBackupProviderEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.cloudBackupProviderEnabled)
    }

    @Test
    fun `restoring a settings backup cannot silently turn custom assistants on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(customAssistantsEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.customAssistantsEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.customAssistantsEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.modelShelfEnabled)
        assertFalse(restored.fasterEngineEnabled)
        assertFalse(restored.quickOfflineCommandsEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn the Model shelf on or restore a token`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(modelShelfEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.modelShelfEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\nhuggingface.hub.token=hf_notreal\n",
        )
        assertFalse(restored.modelShelfEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.supervisedPhoneControlEnabled)
        assertFalse(restored.fasterEngineEnabled)
        assertFalse(restored.quickOfflineCommandsEnabled)
        assertFalse(restored.recordAndReplayEnabled)
        assertFalse(restored.customAssistantsEnabled)
        assertFalse(encoded.contains("huggingface.hub.token"))
        assertFalse(encoded.contains("hf_"))
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn supervised phone control on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(supervisedPhoneControlEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.supervisedPhoneControlEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.supervisedPhoneControlEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.modelShelfEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `trusted autonomy defaults off, survives a restart and a restore forces it off`() {
        assertFalse(AssistantCapabilitySettings().trustedAutonomyEnabled)
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(trustedAutonomyEnabled = true, supervisedPhoneControlEnabled = true),
        )
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).trustedAutonomyEnabled)
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).trustedAutonomyEnabled)
    }

    @Test
    fun `record and replay defaults off and restoring a settings backup cannot silently turn it on`() {
        val defaults = AssistantCapabilitySettings()
        assertFalse(defaults.recordAndReplayEnabled)
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(recordAndReplayEnabled = true, supervisedPhoneControlEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.recordAndReplayEnabled)
        assertTrue(live.supervisedPhoneControlEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.recordAndReplayEnabled)
        assertFalse(restored.supervisedPhoneControlEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn the faster engine on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(fasterEngineEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.fasterEngineEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.fasterEngineEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.supervisedPhoneControlEnabled)
        assertFalse(restored.modelShelfEnabled)
        assertFalse(restored.recordAndReplayEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `the faster engine stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().fasterEngineEnabled)
        assertFalse(AssistantCapabilitySettings().fasterEngineEnabled)
        store.save(AssistantCapabilitySettings(fasterEngineEnabled = true))
        assertTrue(store.load().fasterEngineEnabled)
        assertEquals(listOf(AssistantCapability.FASTER_ENGINE), store.load().enabledCapabilities())
    }

    @Test
    fun `supervised phone control stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().supervisedPhoneControlEnabled)
        assertFalse(AssistantCapabilitySettings().supervisedPhoneControlEnabled)
        store.save(AssistantCapabilitySettings(supervisedPhoneControlEnabled = true))
        assertTrue(store.load().supervisedPhoneControlEnabled)
        assertEquals(listOf(AssistantCapability.SUPERVISED_PHONE_CONTROL), store.load().enabledCapabilities())
    }

    @Test
    fun `the Model shelf stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().modelShelfEnabled)
        assertFalse(AssistantCapabilitySettings().modelShelfEnabled)
        store.save(AssistantCapabilitySettings(modelShelfEnabled = true))
        assertTrue(store.load().modelShelfEnabled)
        assertEquals(listOf(AssistantCapability.MODEL_SHELF), store.load().enabledCapabilities())
    }

    @Test
    fun `record and replay stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().recordAndReplayEnabled)
        assertFalse(AssistantCapabilitySettings().recordAndReplayEnabled)
        store.save(AssistantCapabilitySettings(recordAndReplayEnabled = true))
        assertTrue(store.load().recordAndReplayEnabled)
        assertEquals(listOf(AssistantCapability.RECORD_AND_REPLAY), store.load().enabledCapabilities())
    }

    @Test
    fun `brain stays off unless the owner enables it and that does not enable other gates`() {
        val file = Files.createTempDirectory("kai-settings").resolve("assistant.settings")
        val store = FileAssistantCapabilitySettingsStore(file)
        store.save(AssistantCapabilitySettings(brainEnabled = true))
        val loaded = FileAssistantCapabilitySettingsStore(file).load()
        assertTrue(loaded.brainEnabled)
        assertEquals(listOf(AssistantCapability.BRAIN), loaded.enabledCapabilities())
        assertFalse(loaded.mcpClientEnabled)
        assertFalse(loaded.mailboxAccessEnabled)
        assertFalse(Files.readString(file).contains("externalControlEnabled"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn quick offline commands on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(quickOfflineCommandsEnabled = true, brainEnabled = true),
        )
        val live = FileAssistantCapabilitySettingsStore.decode(encoded)
        assertTrue(live.quickOfflineCommandsEnabled)
        assertTrue(live.brainEnabled)
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.quickOfflineCommandsEnabled)
        assertFalse(restored.brainEnabled)
        assertFalse(restored.generatedUiEnabled)
        assertFalse(restored.supervisedPhoneControlEnabled)
        assertFalse(restored.fasterEngineEnabled)
        assertFalse(restored.modelShelfEnabled)
        assertFalse(restored.recordAndReplayEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn Talk to PC on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(talkToPcEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).talkToPcEnabled)
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.TALK_TO_PC))
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).talkToPcEnabled)
        assertFalse(AssistantCapabilitySettings().talkToPcEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.talkToPcEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `Talk to PC stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().talkToPcEnabled)
        assertFalse(AssistantCapabilitySettings().talkToPcEnabled)
        store.save(AssistantCapabilitySettings(talkToPcEnabled = true))
        assertTrue(store.load().talkToPcEnabled)
        assertEquals(listOf(AssistantCapability.TALK_TO_PC), store.load().enabledCapabilities())
    }

    @Test
    fun `restoring a settings backup cannot silently turn folded thinking on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(showFoldedThinkingEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).showFoldedThinkingEnabled)
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.FOLDED_THINKING))
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).showFoldedThinkingEnabled)
        assertFalse(AssistantCapabilitySettings().showFoldedThinkingEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.showFoldedThinkingEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
    }

    @Test
    fun `restoring a settings backup cannot silently turn the volume down emergency stop on`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(emergencyStopGestureEnabled = true, brainEnabled = true),
        )
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).emergencyStopGestureEnabled)
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).isEnabled(AssistantCapability.EMERGENCY_STOP_GESTURE))
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            encoded + "\nexternalControlEnabled=true\nallowUiActions=true\n",
        )
        assertFalse(restored.emergencyStopGestureEnabled)
        assertFalse(restored.isEnabled(AssistantCapability.EMERGENCY_STOP_GESTURE))
        assertFalse(restored.brainEnabled)
        assertFalse(AssistantCapabilitySettings().emergencyStopGestureEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.emergencyStopGestureEnabled)
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("secret"))
        assertFalse(encoded.contains("token"))
    }

    @Test
    fun `faster engine tools stay off unless the owner enables them, and a restore turns them off`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().fasterEngineToolsEnabled)
        assertFalse(AssistantCapabilitySettings.DISABLED.fasterEngineToolsEnabled)
        store.save(AssistantCapabilitySettings(fasterEngineToolsEnabled = true))
        assertEquals(listOf(AssistantCapability.FASTER_ENGINE_TOOLS), store.load().enabledCapabilities())
        val encoded = FileAssistantCapabilitySettingsStore.encode(AssistantCapabilitySettings(fasterEngineToolsEnabled = true))
        assertTrue(FileAssistantCapabilitySettingsStore.decode(encoded).fasterEngineToolsEnabled)
        assertFalse(FileAssistantCapabilitySettingsStore.decodeForRestore(encoded).fasterEngineToolsEnabled)
    }

    @Test
    fun `folded thinking stays off unless the owner enables it`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().showFoldedThinkingEnabled)
        assertFalse(AssistantCapabilitySettings().showFoldedThinkingEnabled)
        store.save(AssistantCapabilitySettings(showFoldedThinkingEnabled = true))
        assertTrue(store.load().showFoldedThinkingEnabled)
        assertEquals(listOf(AssistantCapability.FOLDED_THINKING), store.load().enabledCapabilities())
    }

    @Test
    fun `quick offline commands stay off unless the owner enables them`() {
        val store = InMemoryAssistantCapabilitySettingsStore()
        assertFalse(store.load().quickOfflineCommandsEnabled)
        assertFalse(AssistantCapabilitySettings().quickOfflineCommandsEnabled)
        store.save(AssistantCapabilitySettings(quickOfflineCommandsEnabled = true))
        assertTrue(store.load().quickOfflineCommandsEnabled)
        assertEquals(listOf(AssistantCapability.QUICK_OFFLINE_COMMANDS), store.load().enabledCapabilities())
    }
}

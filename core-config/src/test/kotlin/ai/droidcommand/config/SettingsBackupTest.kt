package ai.droidcommand.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsBackupTest {
    @Test
    fun `export never contains secrets keys or tokens`() {
        val exported = assertIs<SettingsBackup.Export.Ready>(
            SettingsBackup.encode(
                allOn(),
                localShareEncoded = "# droidcommand share on-phone model v1\nversion=1\nenabled=true\nport=18432\n",
            ),
        )
        val text = exported.text
        assertFalse(text.contains("password", ignoreCase = true), text)
        assertFalse(text.contains("passwd", ignoreCase = true), text)
        assertFalse(text.contains("api_key", ignoreCase = true), text)
        assertFalse(text.contains("apiKey"), text)
        assertFalse(text.contains("secret", ignoreCase = true), text)
        assertFalse(text.contains("token", ignoreCase = true), text)
        assertFalse(text.contains("hf_"), text)
        assertFalse(text.contains("dca_"), text)
        assertFalse(text.contains("huggingface.hub"), text)
        assertFalse(text.contains("huggingface.hub.token"), text)
        assertFalse(text.contains("externalControlEnabled"), text)
        assertFalse(text.contains("allowUiActions"), text)
        assertFalse(text.contains("enabled_accessibility_services"), text)
        assertFalse(text.contains("DcaAccessibilityService"), text)
        assertFalse(text.contains("sk-ant-"), text)
        assertFalse(text.contains("ANTHROPIC_API_KEY"), text)
        assertFalse(text.contains("OPENAI_API_KEY"), text)
        assertFalse(text.contains("claude-code"), text)
        assertFalse(text.contains("@openai/codex"), text)
        assertTrue(text.contains("kind=${SettingsBackup.KIND}"))
        assertTrue(text.contains("supervisedPhoneControlEnabled=true"))
        assertTrue(text.contains("talkToPcEnabled=true"))
        assertTrue(text.contains("enabled=true"))
    }

    @Test
    fun `export refuses a local-share blob that smuggles a share key`() {
        val rejected = assertIs<SettingsBackup.Export.Rejected>(
            SettingsBackup.encode(
                AssistantCapabilitySettings(brainEnabled = true),
                localShareEncoded = "enabled=true\nport=9\ntoken=dca_should_never_be_saved\n",
            ),
        )
        assertTrue(rejected.reason.contains("secret") || rejected.reason.contains("Share-server"), rejected.reason)
    }

    @Test
    fun `round-trip restore forces every off-by-default feature switch off`() {
        val original = allOn()
        for (capability in AssistantCapability.entries) {
            assertTrue(original.isEnabled(capability), capability.wireName)
        }
        val exported = assertIs<SettingsBackup.Export.Ready>(
            SettingsBackup.encode(
                original,
                localShareEncoded = "version=1\nenabled=true\nport=2048\n",
            ),
        )
        val parsed = assertIs<SettingsBackup.Parse.Ready>(SettingsBackup.parse(exported.text))
        assertEquals(AssistantCapabilitySettings.DISABLED, parsed.capabilities)
        for (capability in AssistantCapability.entries) {
            assertFalse(parsed.capabilities.isEnabled(capability), capability.wireName)
        }
        assertFalse(parsed.capabilities.brainEnabled)
        assertFalse(parsed.capabilities.botMakerEnabled)
        assertFalse(parsed.capabilities.skillScriptsEnabled)
        assertFalse(parsed.capabilities.mcpClientEnabled)
        assertFalse(parsed.capabilities.linuxEnvironmentEnabled)
        assertFalse(parsed.capabilities.backgroundAutomationEnabled)
        assertFalse(parsed.capabilities.mailboxAccessEnabled)
        assertFalse(parsed.capabilities.smsAccessEnabled)
        assertFalse(parsed.capabilities.cloudTransferEnabled)
        assertFalse(parsed.capabilities.kaiBuildEnabled)
        val share = assertNotNull(parsed.localShareEncoded)
        assertTrue(share.contains("enabled=true"))
        assertTrue(share.contains("port=2048"))
        assertFalse(share.contains("dca_"))
        val store = InMemoryAssistantCapabilitySettingsStore(AssistantCapabilitySettings.DISABLED)
        store.save(parsed.capabilities)
        assertEquals(parsed.capabilities, store.load())
        assertFalse(store.load().fasterEngineEnabled)
        assertFalse(store.load().supervisedPhoneControlEnabled)
        assertFalse(store.load().brainEnabled)
    }

    @Test
    fun `legacy capability-settings file still restores and forces switches off`() {
        val encoded = FileAssistantCapabilitySettingsStore.encode(
            AssistantCapabilitySettings(
                supervisedPhoneControlEnabled = true,
                fasterEngineEnabled = true,
                quickOfflineCommandsEnabled = true,
                modelShelfEnabled = true,
                recordAndReplayEnabled = true,
                customAssistantsEnabled = true,
                brainEnabled = true,
            ),
        )
        val parsed = assertIs<SettingsBackup.Parse.Ready>(SettingsBackup.parse(encoded))
        assertNull(parsed.localShareEncoded)
        assertFalse(parsed.capabilities.supervisedPhoneControlEnabled)
        assertFalse(parsed.capabilities.fasterEngineEnabled)
        assertFalse(parsed.capabilities.quickOfflineCommandsEnabled)
        assertFalse(parsed.capabilities.modelShelfEnabled)
        assertFalse(parsed.capabilities.recordAndReplayEnabled)
        assertFalse(parsed.capabilities.customAssistantsEnabled)
        assertFalse(parsed.capabilities.brainEnabled)
        assertEquals(AssistantCapabilitySettings.DISABLED, parsed.capabilities)
    }

    @Test
    fun `restore refuses secrets and does not enable remote control or UI actions`() {
        val exported = assertIs<SettingsBackup.Export.Ready>(SettingsBackup.encode(allOn()))
        val withSecrets = exported.text + "\n----- extra -----\nhuggingface.hub.token=hf_notreal\nallowUiActions=true\nexternalControlEnabled=true\n"
        val rejected = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(withSecrets))
        assertTrue(
            rejected.reason.contains("secret") ||
                rejected.reason.contains("Hugging Face") ||
                rejected.reason.contains("extra"),
            rejected.reason,
        )
        val smuggled = """
            kind=${SettingsBackup.KIND}
            version=${SettingsBackup.VERSION}
            ${SettingsBackup.BEGIN_CAPABILITIES}
            version=1
            brainEnabled=true
            huggingface.hub.token=hf_notreal
            ${SettingsBackup.END_CAPABILITIES}
        """.trimIndent()
        val secretFile = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(smuggled))
        assertTrue(secretFile.reason.contains("Hugging Face") || secretFile.reason.contains("secret"), secretFile.reason)
    }

    @Test
    fun `restore refuses accessibility service enablement from a smuggled system setting`() {
        val exported = assertIs<SettingsBackup.Export.Ready>(SettingsBackup.encode(allOn()))
        val parsed = assertIs<SettingsBackup.Parse.Ready>(SettingsBackup.parse(exported.text))
        assertFalse(parsed.capabilities.supervisedPhoneControlEnabled)
        val poisoned = envelope(
            "brainEnabled=true",
            "enabled_accessibility_services=ai.droidcommand.app/ai.droidcommand.app.supervised.DcaAccessibilityService",
        )
        val rejected = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(poisoned))
        assertTrue(rejected.reason.contains("secret") || rejected.reason.contains("not restored"), rejected.reason)
        val named = envelope("DcaAccessibilityService=true")
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(named))
    }

    @Test
    fun `restore refuses Claude Code and Codex vendor keys and never turns supervised control on`() {
        val exported = assertIs<SettingsBackup.Export.Ready>(SettingsBackup.encode(allOn()))
        val parsed = assertIs<SettingsBackup.Parse.Ready>(SettingsBackup.parse(exported.text))
        assertFalse(parsed.capabilities.supervisedPhoneControlEnabled)
        assertFalse(parsed.capabilities.recordAndReplayEnabled)
        val anthropic = envelope("ANTHROPIC_API_KEY=sk-ant-api03-notreal")
        val anthropicRejected = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(anthropic))
        assertTrue(anthropicRejected.reason.contains("secret"), anthropicRejected.reason)
        val openai = envelope("OPENAI_API_KEY=sk-notarealopenaiapikeyvalue0123456789")
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(openai))
        val rawSk = envelope("brainEnabled=true", "vendorKey=sk-ant-notreal")
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(rawSk))
    }

    @Test
    fun `malformed empty oversized and binary files are rejected`() {
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(""))
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse("{not a settings backup}"))
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse("hello world"))
        assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse("kind=droidcommand-settings-backup\nversion=99\n"))
        val binary = "kind=${SettingsBackup.KIND}\nversion=1\n\u0000payload"
        val binaryRejected = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(binary))
        assertTrue(binaryRejected.reason.contains("binary") || binaryRejected.reason.contains("not a"), binaryRejected.reason)
        val oversized = "x".repeat(SettingsBackup.MAX_BYTES + 8)
        val big = assertIs<SettingsBackup.Parse.Rejected>(SettingsBackup.parse(oversized))
        assertTrue(big.reason.contains("larger"), big.reason)
    }

    @Test
    fun `file store restoreFromBackup uses decodeForRestore`() {
        val file = java.nio.file.Files.createTempDirectory("settings-backup").resolve("assistant.settings")
        val store = FileAssistantCapabilitySettingsStore(file)
        store.save(AssistantCapabilitySettings(supervisedPhoneControlEnabled = true, brainEnabled = true))
        val raw = java.nio.file.Files.readString(file)
        assertTrue(raw.contains("supervisedPhoneControlEnabled=true"))
        store.restoreFromBackup(
            raw + "\nexternalControlEnabled=true\nallowUiActions=true\nhuggingface.hub.token=hf_notreal\n",
        )
        val loaded = store.load()
        assertFalse(loaded.supervisedPhoneControlEnabled)
        assertFalse(loaded.brainEnabled)
        assertEquals(AssistantCapabilitySettings.DISABLED, loaded)
        val written = java.nio.file.Files.readString(file)
        assertFalse(written.contains("hf_"))
        assertFalse(written.contains("externalControlEnabled"))
        assertFalse(written.contains("allowUiActions"))
    }

    @Test
    fun `summary names built-in features switched off`() {
        val previous = AssistantCapabilitySettings(
            supervisedPhoneControlEnabled = true,
            fasterEngineEnabled = true,
            talkToPcEnabled = true,
            brainEnabled = true,
            showFoldedThinkingEnabled = true,
            emergencyStopGestureEnabled = true,
        )
        val restored = FileAssistantCapabilitySettingsStore.decodeForRestore(
            FileAssistantCapabilitySettingsStore.encode(previous),
        )
        val summary = SettingsBackup.summarize(previous, restored, shareWasOn = true)
        assertTrue(summary.contains("Every feature switch is off"), summary)
        assertTrue(summary.contains("including sharing the on-phone model"), summary)
        assertTrue(summary.contains("Switched off by this restore"), summary)
        assertTrue(summary.contains("supervised phone control"), summary)
        assertTrue(summary.contains("Faster engine"), summary)
        assertTrue(summary.contains("Talk to PC"), summary)
        assertTrue(summary.contains("folded thinking in Chat"), summary)
        assertTrue(summary.contains("Volume Down emergency stop"), summary)
        assertTrue(summary.contains("Share on-phone model was on and is now off"), summary)
        assertTrue(summary.contains("Brain notes"), summary)
        assertFalse(summary.contains("Still on from the file"), summary)
        assertTrue(summary.contains("Remote control was not changed"), summary)
        assertTrue(summary.contains("Keys, tokens and passwords were not restored"), summary)
        assertTrue(restored.enabledCapabilities().isEmpty())
    }

    private fun allOn() = AssistantCapabilitySettings.allEnabled()

    private fun envelope(vararg bodyLines: String): String = buildString {
        appendLine("kind=${SettingsBackup.KIND}")
        appendLine("version=${SettingsBackup.VERSION}")
        appendLine(SettingsBackup.BEGIN_CAPABILITIES)
        appendLine("version=1")
        for (line in bodyLines) appendLine(line)
        appendLine(SettingsBackup.END_CAPABILITIES)
    }
}

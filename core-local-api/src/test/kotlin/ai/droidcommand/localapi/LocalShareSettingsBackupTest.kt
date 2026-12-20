package ai.droidcommand.localapi

import ai.droidcommand.config.AssistantCapabilitySettings
import ai.droidcommand.config.SettingsBackup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalShareSettingsBackupTest {
    @Test
    fun `settings backup round-trip forces sharing off and never carries dca keys`() {
        val shareText = FileLocalShareSettingsStore.encode(LocalShareSettings(enabled = true, port = 9_001))
        assertFalse(shareText.contains("dca_"))
        assertFalse(shareText.contains("token", ignoreCase = true))
        val exported = assertIs<SettingsBackup.Export.Ready>(
            SettingsBackup.encode(
                AssistantCapabilitySettings(fasterEngineEnabled = true, brainEnabled = true),
                localShareEncoded = shareText,
            ),
        )
        assertFalse(exported.text.contains("dca_"))
        assertFalse(exported.text.contains("token", ignoreCase = true))
        val parsed = assertIs<SettingsBackup.Parse.Ready>(SettingsBackup.parse(exported.text))
        assertFalse(parsed.capabilities.fasterEngineEnabled)
        assertFalse(parsed.capabilities.brainEnabled)
        assertEquals(AssistantCapabilitySettings.DISABLED, parsed.capabilities)
        val blob = assertNotNull(parsed.localShareEncoded)
        val restored = FileLocalShareSettingsStore.decodeForRestore(blob)
        assertFalse(restored.enabled)
        assertEquals(9_001, restored.port)
        val dir = java.nio.file.Files.createTempDirectory("share-backup")
        val store = FileLocalShareSettingsStore(dir.resolve("local-share.settings"))
        store.save(LocalShareSettings(enabled = true, port = 80))
        store.restoreFromBackup(blob)
        assertFalse(store.load().enabled)
        assertEquals(9_001, store.load().port)
        val written = java.nio.file.Files.readString(dir.resolve("local-share.settings"))
        assertFalse(written.contains("dca_"))
        assertTrue(written.contains("enabled=false"))
    }
}

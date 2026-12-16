package ai.droidcommand.localapi

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalShareSettingsTest {
    @Test
    fun `defaults off and tokens are not a field`() {
        val settings = LocalShareSettings()
        assertFalse(settings.enabled)
        assertEquals(0, settings.port)
        assertEquals(LocalShareSettings.DISABLED, settings)
        val encoded = FileLocalShareSettingsStore.encode(LocalShareSettings(enabled = true, port = 18432))
        assertFalse(encoded.contains("dca_"))
        assertFalse(encoded.contains("token", ignoreCase = true))
        assertFalse(encoded.contains("externalControlEnabled"))
        assertFalse(encoded.contains("allowUiActions"))
        assertTrue(encoded.contains("enabled=true"))
    }

    @Test
    fun `missing file and garbage fail closed`() {
        val dir = Files.createTempDirectory("local-share-settings")
        val store = FileLocalShareSettingsStore(dir.resolve("share.settings"))
        assertEquals(LocalShareSettings.DISABLED, store.load())
        Files.writeString(dir.resolve("share.settings"), "this is not a settings file")
        assertFalse(store.load().enabled)
    }

    @Test
    fun `restore forces sharing off and never writes tokens`() {
        val dir = Files.createTempDirectory("local-share-restore")
        val file = dir.resolve("share.settings")
        val store = FileLocalShareSettingsStore(file)
        store.save(LocalShareSettings(enabled = true, port = 2048))
        val snapshot = Files.readString(file)
        assertTrue(snapshot.contains("enabled=true"))
        val restored = FileLocalShareSettingsStore.decodeForRestore(
            """
            enabled=true
            port=2048
            token=dca_should_never_be_read
            externalControlEnabled=true
            allowUiActions=true
            """.trimIndent(),
        )
        assertFalse(restored.enabled)
        assertEquals(2048, restored.port)
        store.restoreFromBackup(snapshot)
        assertFalse(store.load().enabled)
        assertEquals(2048, store.load().port)
        val written = Files.readString(file)
        assertFalse(written.contains("dca_"))
        assertFalse(written.contains("token", ignoreCase = true))
        assertTrue(written.contains("enabled=false"))
    }

    @Test
    fun `in-memory store starts disabled`() {
        val store = InMemoryLocalShareSettingsStore()
        assertFalse(store.load().enabled)
        store.save(LocalShareSettings(enabled = true, port = 0))
        assertTrue(store.load().enabled)
    }
}

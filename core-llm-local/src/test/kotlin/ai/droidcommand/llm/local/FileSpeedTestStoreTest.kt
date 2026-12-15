package ai.droidcommand.llm.local

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileSpeedTestStoreTest {
    @Test
    fun `round-trips a sample on this phone and never mentions a token`() {
        val file = Files.createTempDirectory("speed-tests").resolve("local-speed-tests.txt")
        val store = FileSpeedTestStore(file)
        val sample = SavedSpeedTest(
            modelId = "hf-abc123",
            tokensPerSecond = 7.25,
            backend = "CPU",
            savedAtMs = 1_700_000_000_000L,
            loadMillis = 900,
            firstTextMillis = 40.5,
            generatedTokens = 16,
        )
        store.save(sample)
        val loaded = store.find("hf-abc123")!!
        assertEquals(sample, loaded)
        val text = Files.readString(file)
        assertTrue(text.contains("this phone only"))
        assertTrue(text.contains("never uploaded"))
        assertTrue(!text.contains("hf_"))
        assertTrue(!text.contains("huggingface.hub.token"))
    }

    @Test
    fun `a missing or garbled file is an empty list`() {
        val dir = Files.createTempDirectory("speed-tests")
        assertEquals(emptyList(), FileSpeedTestStore(dir.resolve("missing.txt")).load())
        val garbled = dir.resolve("garbled.txt")
        Files.writeString(garbled, "not a speed test {\"tps\":1}")
        assertEquals(emptyList(), FileSpeedTestStore(garbled).load())
    }
}

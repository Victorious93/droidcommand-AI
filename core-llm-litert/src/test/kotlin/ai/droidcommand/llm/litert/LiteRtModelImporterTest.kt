package ai.droidcommand.llm.litert

import java.io.ByteArrayInputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LiteRtModelImporterTest {
    private val dir = Files.createTempDirectory("litert-import").toFile().also { it.deleteOnExit() }

    @Test
    fun `a dummy litertlm file is copied, hashed, and given a litert id`() {
        val bytes = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val importer = LiteRtModelImporter(dir, nowMillis = { 99L })
        val outcome = importer.importFrom("gemma.litertlm", ByteArrayInputStream(bytes), bytes.size.toLong(), emptySet())
        val imported = assertIs<LiteRtImportOutcome.Imported>(outcome)
        assertTrue(imported.model.id.startsWith(LiteRtModelImporter.ID_PREFIX))
        assertEquals("gemma", imported.model.displayName)
        assertEquals(bytes.size.toLong(), imported.model.sizeBytes)
        assertEquals(99L, imported.model.importedAtMillis)
        assertTrue(imported.model.path.endsWith(".litertlm"))
    }

    @Test
    fun `a GGUF file is refused and nothing is kept`() {
        val bytes = "GGUF".toByteArray() + ByteArray(8)
        val before = dir.list()?.toList().orEmpty()
        val outcome = LiteRtModelImporter(dir).importFrom("model.gguf", ByteArrayInputStream(bytes), bytes.size.toLong(), emptySet())
        val rejected = assertIs<LiteRtImportOutcome.Rejected>(outcome)
        assertEquals(LiteRtModelFile.IS_GGUF, rejected.reason)
        assertEquals(before, dir.list()?.toList().orEmpty())
    }

    @Test
    fun `importing the same bytes twice reports a duplicate`() {
        val bytes = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0)
        val first = assertIs<LiteRtImportOutcome.Imported>(
            LiteRtModelImporter(dir).importFrom("a.litertlm", ByteArrayInputStream(bytes), bytes.size.toLong(), emptySet()),
        )
        val second = LiteRtModelImporter(dir).importFrom(
            "a.litertlm",
            ByteArrayInputStream(bytes),
            bytes.size.toLong(),
            setOf(first.model.id),
        )
        assertEquals(LiteRtImportOutcome.Duplicate(first.model.id), second)
    }
}

package ai.droidcommand.communications

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A damaged `drafts.json` never turns drafting on. The file is read all or nothing: one draft missing a required field, a
 * top-level value that is not an object, or an empty file makes the whole file unreadable, so even the conversations the owner
 * switched on in it are not trusted, drafting reads as off everywhere, and the file is kept renamed for the owner to inspect.
 * Tests only: pins current behaviour, no behaviour change.
 */
class DamagedDraftsFileTest {
    private val dir = Files.createTempDirectory("comms-damaged-drafts").toFile()
    private val file = dir.resolve("drafts.json")

    private fun kept() = dir.listFiles().orEmpty().filter { it.name.startsWith("drafts.json.corrupt-") }

    private fun goodFile(): String {
        val inbox = DraftInbox(JsonFileDraftStore(file))
        inbox.enable("c1")
        return file.readText()
    }

    private fun assertOffAndKept(content: String) {
        val inbox = DraftInbox(JsonFileDraftStore(file))
        assertTrue(inbox.enabledAt().isEmpty(), "no conversation stays switched on")
        assertTrue(inbox.drafts().isEmpty())
        assertEquals(listOf(content), kept().map { it.readText() }, "the unreadable file is kept, unchanged")
    }

    @Test
    fun oneDraftWithoutItsTextMakesTheWholeFileUnreadableNotPartlyTrusted() {
        try {
            goodFile()
            val bad = "{\"enabledAt\":{\"c1\":1},\"drafts\":[{\"id\":\"d1\",\"conversation\":\"c1\",\"messageId\":\"m1\",\"createdAtMs\":1}]}"
            file.writeText(bad)
            assertOffAndKept(bad)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aFileThatIsNotAnObjectSwitchesNothingOnAndIsKept() {
        try {
            goodFile()
            val bad = "[\"c1\"]"
            file.writeText(bad)
            assertOffAndKept(bad)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anEmptyFileSwitchesNothingOnAndIsKept() {
        try {
            goodFile()
            file.writeText("")
            assertOffAndKept("")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aLeftoverTempFileFromAnInterruptedSaveIsNotReadInPlaceOfTheCommittedFile() {
        try {
            val good = goodFile()
            dir.resolve("drafts.json.tmp").writeText("{\"enabledAt\":{\"other\":1}}")
            val inbox = DraftInbox(JsonFileDraftStore(file))
            assertEquals(setOf("c1"), inbox.enabledAt().keys)
            assertEquals(good, file.readText())
            assertEquals(0, kept().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}

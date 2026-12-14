package ai.droidcommand.communications

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class DraftFileTest {
    @Test
    fun anUnreadableDraftFileIsKeptAsideAndNotOverwritten() {
        val dir = Files.createTempDirectory("comms-drafts").toFile()
        try {
            val file = dir.resolve("drafts.json").apply { writeText("{\"drafts\":[") }
            val inbox = DraftInbox(JsonFileDraftStore(file))
            inbox.enable("c1") // the first save after the failed load
            val kept = dir.listFiles().orEmpty().single { it.name.startsWith("drafts.json.corrupt-") }
            assertEquals("{\"drafts\":[", kept.readText())
            assertEquals(setOf("c1"), JsonFileDraftStore(file).load().enabledAt.keys)
        } finally {
            dir.deleteRecursively()
        }
    }
}

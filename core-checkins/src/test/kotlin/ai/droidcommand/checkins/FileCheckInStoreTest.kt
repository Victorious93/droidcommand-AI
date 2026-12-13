package ai.droidcommand.checkins

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileCheckInStoreTest {
    @Test
    fun `file store round-trips a check-in and a history note`() {
        val dir = Files.createTempDirectory("checkins")
        val store = FileCheckInStore(dir.resolve("check-ins.txt"))
        val history = FileCheckInHistoryStore(dir.resolve("history.txt"))
        val item = CheckIn(
            id = "abc123abc123",
            prompt = "Summarize anything new\nin my fleet repos",
            schedule = CheckInSchedule.DailyAt(8, 15),
            createdAtMillis = 42L,
        )
        store.save(item)
        val loaded = FileCheckInStore(dir.resolve("check-ins.txt")).get("abc123abc123")
        assertEquals(item, loaded)
        val note = CheckInNote("note1", item.id, item.prompt, 99L, true, "quiet today")
        history.add(note)
        assertEquals(note, FileCheckInHistoryStore(dir.resolve("history.txt")).get("note1"))
        val encoded = Files.readString(dir.resolve("check-ins.txt"))
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("api_key"))
        assertFalse(encoded.contains("secret"))
        assertTrue(encoded.contains("abc123abc123"))
    }
}

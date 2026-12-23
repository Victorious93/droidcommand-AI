package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A damaged `grants.json` never widens authority. The file is read all or nothing: one entry without its `id` or `caller`, or a
 * top-level value that is not a list, makes the whole file unreadable, so even its good entries are not trusted, the file is
 * kept renamed, and the store opens empty. A permission name this build does not know is dropped from its grant, so the grant
 * can only get narrower. Tests only: pins current behaviour, no behaviour change.
 */
class DamagedGrantsFileTest {
    private val dir: Path = Files.createTempDirectory("comms-damaged-grants")
    private val file: Path = dir.resolve("grants.json")

    private fun keptCopies() = Files.list(dir).use { s -> s.filter { it.fileName.toString().startsWith("grants.json.corrupt-") }.count() }

    private fun goodGrantFile(): String {
        val store = JsonFileGrantStore(file)
        store.add(CommsGrant("good", "bots", null, null, setOf(CommsPermission.SEND_MESSAGES), null, false, 1L))
        return String(Files.readAllBytes(file))
    }

    @Test
    fun oneEntryWithoutACallerMakesTheWholeFileUnreadableNotPartlyTrusted() {
        val good = goodGrantFile()
        Files.write(file, good.trimEnd().removeSuffix("]").plus(""",{"id":"x","permissions":["SEND_MESSAGES"]}]""").toByteArray())
        val reopened = JsonFileGrantStore(file)
        assertTrue(reopened.list().isEmpty(), "the good entry is not trusted either")
        assertEquals(1L, keptCopies(), "the unreadable file is kept, renamed")
    }

    @Test
    fun aFileThatIsNotAListGrantsNothingAndIsKept() {
        goodGrantFile()
        Files.write(file, """{"id":"good","caller":"bots","permissions":["SEND_MESSAGES"]}""".toByteArray())
        assertTrue(JsonFileGrantStore(file).list().isEmpty())
        assertEquals(1L, keptCopies())
    }

    @Test
    fun anUnknownPermissionNameIsDroppedAndTheRestOfTheGrantIsKept() {
        val good = goodGrantFile()
        assertTrue(good.contains("\"SEND_MESSAGES\""))
        Files.write(file, good.replace("[\"SEND_MESSAGES\"]", "[\"SEND_MESSAGES\",\"ROOT_EVERYTHING\"]").toByteArray())
        val grant = JsonFileGrantStore(file).list().single()
        assertEquals(setOf(CommsPermission.SEND_MESSAGES), grant.permissions)
        assertEquals(0L, keptCopies())
    }

    @Test
    fun aGrantWhoseOnlyPermissionIsUnknownGrantsNothing() {
        val good = goodGrantFile()
        Files.write(file, good.replace("[\"SEND_MESSAGES\"]", "[\"ROOT_EVERYTHING\"]").toByteArray())
        assertTrue(JsonFileGrantStore(file).list().single().permissions.isEmpty())
    }
}

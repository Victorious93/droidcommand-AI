package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Revoking a grant must take effect while the app runs even when the change cannot be stored: the owner is told the save
 * failed, but the grant must not stay usable. (A restart would still read the older file; that gap is listed in
 * `docs/COMMUNICATIONS_REMAINING_WORK.md` and is deliberately not asserted here.)
 */
class RevokeFailedWriteTest {
    private val dir: Path = Files.createTempDirectory("comms-revoke-failed-write")

    /** A directory where the temp file goes makes every later write of [name] fail. */
    private fun blockWrites(name: String) = Files.createDirectory(dir.resolve("$name.tmp"))

    private fun unblockWrites(name: String) = Files.delete(dir.resolve("$name.tmp"))

    private fun grant(id: String, caller: String = "bots") =
        CommsGrant(id, caller, null, null, setOf(CommsPermission.ENABLE_AUTO_REPLY), null, false, 1L)

    @Test
    fun aRevokeThatCannotBeSavedStillRevokesWhileRunningAndTellsTheCaller() {
        val store = JsonFileGrantStore(dir.resolve("grants.json"))
        store.add(grant("g"))

        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revoke("g") }
        assertTrue(store.list().single { it.id == "g" }.revoked, "the grant must not stay usable")
    }

    @Test
    fun aRevokeAllThatCannotBeSavedRevokesEveryGrantOfThatCallerOnly() {
        val store = JsonFileGrantStore(dir.resolve("grants.json"))
        store.add(grant("a1", "bots"))
        store.add(grant("a2", "bots"))
        store.add(grant("b1", "sms"))

        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revokeAll("bots") }
        val byId = store.list().associateBy { it.id }
        assertTrue(byId.getValue("a1").revoked)
        assertTrue(byId.getValue("a2").revoked)
        assertFalse(byId.getValue("b1").revoked, "another caller's grant is untouched")
    }

    @Test
    fun aRevokeOfAnUnknownGrantDoesNotTouchTheFile() {
        val file = dir.resolve("grants.json")
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json") // a write would throw, so a clean false proves no write was tried

        assertFalse(store.revoke("missing"))
        assertEquals(0, store.revokeAll("nobody"))
    }

    @Test
    fun aRevokeThatWasSavedSurvivesAReopen() {
        val file = dir.resolve("grants.json")
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        assertTrue(store.revoke("g"))
        assertTrue(JsonFileGrantStore(file).list().single().revoked)
    }

    @Test
    fun aLaterSuccessfulSaveStoresTheRevokeThatFailedBefore() {
        val file = dir.resolve("grants.json")
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revoke("g") }

        unblockWrites("grants.json")
        store.add(grant("other"))
        assertTrue(JsonFileGrantStore(file).list().single { it.id == "g" }.revoked, "the next successful save carries the revoke")
    }
}

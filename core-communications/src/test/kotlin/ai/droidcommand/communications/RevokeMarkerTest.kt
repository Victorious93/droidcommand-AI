package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A revoke that cannot be saved must also survive a restart. The grant store leaves a small revoke marker next to `grants.json`;
 * it is applied when the store is opened and removed once the file holds the same revokes.
 */
class RevokeMarkerTest {
    private val dir: Path = Files.createTempDirectory("comms-revoke-marker")
    private val file: Path = dir.resolve("grants.json")
    private val marker: Path = dir.resolve("grants.json.revoked")

    /** A directory where the temp file goes makes every later write of [name] fail. */
    private fun blockWrites(name: String) = Files.createDirectory(dir.resolve("$name.tmp"))

    private fun unblockWrites(name: String) = Files.delete(dir.resolve("$name.tmp"))

    private fun grant(id: String, caller: String = "bots") =
        CommsGrant(id, caller, null, null, setOf(CommsPermission.ENABLE_AUTO_REPLY), null, false, 1L)

    private fun revoked(store: JsonFileGrantStore) = store.list().filter { it.revoked }.map { it.id }.sorted()

    @Test
    fun aRevokeThatCouldNotBeSavedStaysRevokedAfterARestart() {
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revoke("g") }
        assertTrue(Files.exists(marker))

        val reopened = JsonFileGrantStore(file) // the file still says the grant is live
        assertEquals(listOf("g"), revoked(reopened))
    }

    @Test
    fun aRevokeAllThatCouldNotBeSavedStaysRevokedAfterARestartForThatCallerOnly() {
        val store = JsonFileGrantStore(file)
        store.add(grant("a1", "bots"))
        store.add(grant("a2", "bots"))
        store.add(grant("b1", "sms"))
        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revokeAll("bots") }

        assertEquals(listOf("a1", "a2"), revoked(JsonFileGrantStore(file)))
    }

    @Test
    fun theMarkerIsRemovedAfterTheNextSuccessfulSaveAndTheFileHoldsTheRevoke() {
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json")
        assertFailsWith<Exception> { store.revoke("g") }
        unblockWrites("grants.json")

        store.add(grant("other"))
        assertFalse(Files.exists(marker))
        assertEquals(listOf("g"), revoked(JsonFileGrantStore(file)))
    }

    @Test
    fun aRevokeThatWasSavedLeavesNoMarker() {
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        assertTrue(store.revoke("g"))
        assertFalse(Files.exists(marker))
    }

    @Test
    fun unknownRevokesAndFailedAddsLeaveNoMarker() {
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json")
        assertFalse(store.revoke("missing"))
        assertEquals(0, store.revokeAll("nobody"))
        assertFailsWith<Exception> { store.add(grant("h")) }
        assertFalse(Files.exists(marker))
        assertEquals(emptyList(), revoked(JsonFileGrantStore(file)))
    }

    @Test
    fun anUnreadableMarkerRevokesEveryGrant() {
        val store = JsonFileGrantStore(file)
        store.add(grant("a"))
        store.add(grant("b", "sms"))
        Files.writeString(marker, "not json {")

        assertEquals(listOf("a", "b"), revoked(JsonFileGrantStore(file)))
    }

    @Test
    fun nonStringMarkerIdsRevokeEveryGrant() {
        val store = JsonFileGrantStore(file)
        store.add(grant("a"))
        store.add(grant("b"))
        for (invalid in listOf("[1]", "[true]", "[null]", "[\"a\",false]", "[]")) {
            Files.writeString(marker, invalid)
            assertEquals(listOf("a", "b"), revoked(JsonFileGrantStore(file)), invalid)
        }
    }

    @Test
    fun aDanglingMarkerLinkDoesNotLookLikeAnAbsentMarker() {
        val store = JsonFileGrantStore(file)
        store.add(grant("a"))
        Files.createSymbolicLink(marker, dir.resolve("missing-marker-target"))

        assertEquals(listOf("a"), revoked(JsonFileGrantStore(file)))
    }

    @Test
    fun aMarkerNamingAnUnknownGrantChangesNothingElse() {
        val store = JsonFileGrantStore(file)
        store.add(grant("a"))
        Files.writeString(marker, "[\"ghost\"]")

        val reopened = JsonFileGrantStore(file)
        assertEquals(listOf("a"), reopened.list().map { it.id })
        assertEquals(emptyList(), revoked(reopened))
    }

    @Test
    fun ifTheMarkerCannotBeWrittenEitherTheOriginalErrorStillReachesTheCaller() {
        val store = JsonFileGrantStore(file)
        store.add(grant("g"))
        blockWrites("grants.json")
        blockWrites("grants.json.revoked")

        val e = assertFailsWith<Exception> { store.revoke("g") }
        assertTrue(e.suppressed.isNotEmpty(), "the marker failure is attached, not hiding the first error")
        assertTrue(store.list().single().revoked, "still revoked while running")
        assertFalse(Files.exists(marker))
    }
}

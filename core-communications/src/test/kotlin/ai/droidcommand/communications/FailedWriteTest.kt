package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A change that could not be stored must never leave more authority in memory than before it. */
class FailedWriteTest {
    private val dir: Path = Files.createTempDirectory("comms-failed-write")

    /** A directory where the temp file goes makes every later write of [name] fail. */
    private fun blockWrites(name: String) = Files.createDirectory(dir.resolve("$name.tmp"))

    private fun unblockWrites(name: String) = Files.delete(dir.resolve("$name.tmp"))

    private fun grant(id: String) = CommsGrant(id, "bots", null, null, setOf(CommsPermission.ENABLE_AUTO_REPLY), null, false, 1L)

    @Test
    fun aGrantThatWasNotSavedIsNotLiveAndDoesNotReturnWithTheNextSave() {
        val file = dir.resolve("grants.json")
        val store = JsonFileGrantStore(file)
        store.add(grant("kept"))

        blockWrites("grants.json")
        assertFailsWith<Exception> { store.add(grant("lost")) }
        assertEquals(listOf("kept"), store.list().map { it.id })

        unblockWrites("grants.json")
        store.add(grant("later"))
        assertEquals(listOf("kept", "later"), JsonFileGrantStore(file).list().map { it.id })
    }

    @Test
    fun aFailedReplacementLeavesTheEarlierGrantAsItWas() {
        val store = JsonFileGrantStore(dir.resolve("grants.json"))
        store.add(grant("g"))
        blockWrites("grants.json")
        assertFailsWith<Exception> { store.add(grant("g").copy(permissions = CommsPermission.entries.toSet())) }
        assertEquals(listOf(grant("g")), store.list())
    }

    @Test
    fun anApprovalThatWasNotSavedCannotBeUsedAndCanBeGivenAgain() {
        val queue = ApprovalQueue({ 1_000L }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val item = queue.submit("bots", "r1", "hash", "cap", "summary", null, 100_000L)

        blockWrites("approvals.json")
        assertFailsWith<Exception> { queue.decide(item.id, true) }
        assertFalse(queue.consume(item.id))

        unblockWrites("approvals.json")
        assertTrue(queue.decide(item.id, true))
        assertTrue(queue.consume(item.id))
    }

    @Test
    fun aDenialThatWasNotSavedStillHoldsWhileRunning() {
        val queue = ApprovalQueue({ 1_000L }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        val item = queue.submit("bots", "r1", "hash", "cap", "summary", null, 100_000L)
        blockWrites("approvals.json")
        assertFailsWith<Exception> { queue.decide(item.id, false) }
        assertFalse(queue.decide(item.id, true))
    }

    @Test
    fun theEmergencyStopStaysOnWhenReleasingCannotBeSaved() {
        val kill = KillSwitch(persist = { throw java.io.IOException("no space") }, initial = true)
        assertFailsWith<java.io.IOException> { kill.release() }
        assertTrue(kill.engaged)
    }

    @Test
    fun theEmergencyStopEngagesEvenWhenItCannotBeSaved() {
        val kill = KillSwitch(persist = { throw java.io.IOException("no space") })
        assertFailsWith<java.io.IOException> { kill.engage() }
        assertTrue(kill.engaged)
    }
}

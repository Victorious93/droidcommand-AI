package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ApprovalRetentionTest {
    private val dir: Path = Files.createTempDirectory("comms-approvals")

    private var now = 1_000_000L
    private fun queue() = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
    private fun ApprovalQueue.ask(rid: String, ttl: Long = 60_000) =
        submit("com.victorious.bots", rid, "hash", "communications.send_sms", "summary $rid", null, now + ttl)

    private fun stored() = JsonFileApprovalStore(dir.resolve("approvals.json")).load().map { it.requestId }.toSet()

    @Test fun finishedItemsAreForgottenADayAfterTheyExpireAndNotBefore() {
        val q = queue()
        val used = q.ask("used")
        assertTrue(q.decide(used.id, true))
        assertTrue(q.consume(used.id))
        assertTrue(q.decide(q.ask("denied").id, false))
        q.ask("unanswered")

        now += 60_000 + ApprovalQueue.RETAIN_MS
        q.ask("later")
        assertEquals(setOf("used", "denied", "unanswered", "later"), stored(), "exactly at the limit they are kept")

        now += 1
        queue().ask("after-restart")
        assertEquals(setOf("later", "after-restart"), stored())
    }

    @Test fun aForgottenApprovalAuthorisesNothingAndAskingAgainNeedsANewDecision() {
        val q = queue()
        val old = q.ask("same-request")
        assertTrue(q.decide(old.id, true))
        now += 60_000 + ApprovalQueue.RETAIN_MS + 1

        val again = q.ask("same-request")
        assertNotEquals(old.id, again.id)
        assertEquals(ApprovalState.PENDING, again.state)
        assertFalse(q.consume(old.id))
        assertFalse(q.consume(again.id))
    }

    @Test fun anItemStillInsideItsLifetimeIsNeverPruned() {
        val q = queue()
        val long = q.ask("long-lived", ttl = 3 * ApprovalQueue.RETAIN_MS)
        now += 2 * ApprovalQueue.RETAIN_MS
        q.ask("later")
        assertEquals(long.id, q.ask("long-lived").id)
    }
}

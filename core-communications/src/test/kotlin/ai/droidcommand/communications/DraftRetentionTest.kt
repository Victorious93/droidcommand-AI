package ai.droidcommand.communications

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the bounded draft inbox forgets first. Synthetic ids only. */
class DraftRetentionTest {
    @Test fun `a busy conversation cannot make a quiet one forget what it already drafted`() {
        val inbox = DraftInbox(handledCap = 3)
        inbox.markHandled("quiet", "m1")
        repeat(10) { inbox.markHandled("busy", "m$it") }
        inbox.add("busy", "m10", "reply", null)

        assertTrue(inbox.isHandled("quiet", "m1"))
        // The cap still bounds each conversation, oldest first.
        assertFalse(inbox.isHandled("busy", "m7"))
        assertTrue(listOf("m8", "m9", "m10").all { inbox.isHandled("busy", it) })
    }

    @Test fun `per-conversation retention survives a restart`() {
        val dir = Files.createTempDirectory("drafts")
        try {
            val file = dir.resolve("drafts.json").toFile()
            val first = DraftInbox(JsonFileDraftStore(file), handledCap = 2)
            first.markHandled("quiet", "m1")
            repeat(5) { first.markHandled("busy", "m$it") }

            assertTrue(DraftInbox(JsonFileDraftStore(file), handledCap = 2).isHandled("quiet", "m1"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun `the default keeps more per conversation than one archive scan can return`() {
        val inbox = DraftInbox()
        repeat(1_000) { inbox.markHandled("c1", "m$it") }
        assertTrue(inbox.isHandled("c1", "m800")) // a scan reads at most 10 pages of 20
    }

    @Test fun `dismissed drafts are dropped before drafts still waiting for the owner`() {
        val inbox = DraftInbox(draftCap = 2)
        val waiting = inbox.add("c1", "m1", "first", null)
        val dismissed = inbox.add("c1", "m2", "second", null)
        inbox.dismiss(dismissed.id)
        val newest = inbox.add("c1", "m3", "third", null)

        assertEquals(listOf(waiting.id, newest.id), inbox.drafts().map { it.id })
    }

    @Test fun `with nothing dismissed the oldest draft is still dropped`() {
        val inbox = DraftInbox(draftCap = 2)
        inbox.add("c1", "m1", "first", null)
        inbox.add("c1", "m2", "second", null)
        inbox.add("c1", "m3", "third", null)

        assertEquals(listOf("m2", "m3"), inbox.drafts().map { it.messageId })
    }
}

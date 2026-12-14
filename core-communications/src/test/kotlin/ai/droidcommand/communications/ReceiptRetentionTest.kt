package ai.droidcommand.communications

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A full receipt store must not stop the bridge for ever because of old reads, and must never forget anything else. */
class ReceiptRetentionTest {
    private val dir = Files.createTempDirectory("comms-receipts")
    private val file = dir.resolve("receipts.json")
    private val start = 1_800_000_000_000L
    private val later = start + JsonFileReceiptStore.READ_RETAIN_MS + 1

    private fun receipt(id: String, at: Long, cap: String = "communications.read_conversation", state: CommsState = CommsState.COMPLETED) =
        Receipt("com.victorious.bots", id, "hash-$id", cap, state, "ok", "", """{"body":"private"}""", null, at)

    @Test fun oldReadsMakeRoomAndStayGoneAfterARestart() {
        val store = JsonFileReceiptStore(file, capacity = 2)
        store.putIfAbsent(receipt("read-1", start))
        store.putIfAbsent(receipt("read-2", start))

        val next = receipt("read-3", later)
        assertEquals(next, store.putIfAbsent(next))

        val reloaded = JsonFileReceiptStore(file, capacity = 2)
        assertNull(reloaded.get("com.victorious.bots", "read-1"))
        assertNull(reloaded.get("com.victorious.bots", "read-2"))
        assertEquals(next, reloaded.get("com.victorious.bots", "read-3"))
    }

    @Test fun recentReadsAreKept() {
        val store = JsonFileReceiptStore(file, capacity = 1)
        store.putIfAbsent(receipt("read-1", start))

        val refused = store.putIfAbsent(receipt("read-2", later - 2))
        assertEquals("receipt_store_full", refused.code)
        assertNotNull(store.get("com.victorious.bots", "read-1"))
    }

    @Test fun nothingButAReadIsEverForgotten() {
        val kept = listOf(
            "communications.send_sms", "communications.place_call", "communications.create_draft",
            "communications.generate_reply", "communications.import_conversation", "communications.set_auto_reply",
            "communications.cancel_job", "communications.not_in_the_catalogue",
        )
        val store = JsonFileReceiptStore(file, capacity = kept.size + 1)
        kept.forEachIndexed { i, cap -> store.putIfAbsent(receipt("kept-$i", start, cap)) }
        store.putIfAbsent(receipt("read-running", start, state = CommsState.RUNNING))

        val refused = store.putIfAbsent(receipt("new-send", later, "communications.send_sms"))

        assertEquals("receipt_store_full", refused.code)
        kept.indices.forEach { assertNotNull(store.get("com.victorious.bots", "kept-$it")) }
        assertNotNull(store.get("com.victorious.bots", "read-running"), "a running job is still needed to cancel it")
    }
}

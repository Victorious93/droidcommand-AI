package ai.droidcommand.communications

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** When the receipt store is full of evidence that must be kept, the refusal is honest: nothing is recorded or lost. */
class ReceiptStoreFullTest {
    private val dir = Files.createTempDirectory("comms-receipts-full")
    private val file = dir.resolve("receipts.json")
    private val start = 1_800_000_000_000L
    private val caller = "com.victorious.bots"

    private fun receipt(id: String, at: Long, cap: String = "communications.send_sms") =
        Receipt(caller, id, "hash-$id", cap, CommsState.COMPLETED, "ok", "", "{}", null, at)

    @Test fun aRefusedRequestIsNotRecordedAndNotKeptAcrossARestart() {
        val store = JsonFileReceiptStore(file, capacity = 1)
        val kept = receipt("sent-1", start)
        store.putIfAbsent(kept)

        val refused = store.putIfAbsent(receipt("sent-2", start + 1))
        assertEquals(CommsState.REFUSED, refused.state)
        assertEquals("receipt_store_full", refused.code)
        assertNull(store.get(caller, "sent-2"))

        val reloaded = JsonFileReceiptStore(file, capacity = 1)
        assertNull(reloaded.get(caller, "sent-2"))
        assertEquals(kept, reloaded.get(caller, "sent-1"))
    }

    @Test fun anExistingRequestIdStillAnswersWhenFull() {
        val store = JsonFileReceiptStore(file, capacity = 1)
        val kept = receipt("sent-1", start)
        store.putIfAbsent(kept)
        // A retry of a request already on record returns that record; it is not turned into a "store full" refusal.
        assertEquals(kept, store.putIfAbsent(receipt("sent-1", start + 5)))
    }

    @Test fun aRefusedIdCanBeRecordedOnceRoomExists() {
        val full = JsonFileReceiptStore(file, capacity = 1)
        full.putIfAbsent(receipt("sent-1", start))
        assertEquals("receipt_store_full", full.putIfAbsent(receipt("sent-2", start + 1)).code)

        val roomy = JsonFileReceiptStore(file, capacity = 2)
        val second = receipt("sent-2", start + 2)
        assertEquals(second, roomy.putIfAbsent(second))
        assertNotNull(roomy.get(caller, "sent-1"))
    }
}

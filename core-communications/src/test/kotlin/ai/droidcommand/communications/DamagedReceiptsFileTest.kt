package ai.droidcommand.communications

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A partly damaged `receipts.json` makes the store unhealthy, so sends and calls stop, and the file is kept renamed. Unlike the
 * grants file, entries read before the damaged one stay usable in memory (the safe direction: a repeat of those is still caught);
 * entries after it are lost. Acknowledging the loss allows sends again but does not bring lost receipts back or rewrite the
 * file. Tests only: pins current behaviour, no behaviour change.
 */
class DamagedReceiptsFileTest {
    private val dir: Path = Files.createTempDirectory("comms-damaged-receipts")
    private val file: Path = dir.resolve("receipts.json")

    private fun keptCopies() = Files.list(dir).use { s -> s.filter { it.fileName.toString().startsWith("receipts.json.corrupt-") }.count() }

    private fun goodReceiptFile(): String {
        val store = JsonFileReceiptStore(file)
        store.putIfAbsent(Receipt("bots", "send-1", "h1", "communications.send_sms", CommsState.COMPLETED, "ok", "", "{}", null, 1_800_000_000_000L))
        assertNotNull(store.get("bots", "send-1"))
        return String(Files.readAllBytes(file))
    }

    private fun withExtraEntry(good: String, entry: String) = good.trimEnd().removeSuffix("]") + ",$entry]"

    @Test
    fun anEntryWithAnUnknownStateMakesTheStoreUnhealthyAndKeepsTheFile() {
        val bad = withExtraEntry(goodReceiptFile(), """{"caller":"bots","request_id":"x","hash":"h","capability":"communications.send_sms","state":"TELEPORTED"}""")
        Files.write(file, bad.toByteArray())
        val reopened = JsonFileReceiptStore(file)
        assertFalse(reopened.healthy, "sends and calls stop")
        assertNotNull(reopened.get("bots", "send-1"), "entries read before the damage stay usable, so a repeat is still caught")
        assertNull(reopened.get("bots", "x"), "the damaged entry itself is not loaded")
        assertEquals(1L, keptCopies(), "the unreadable file is kept, renamed")
    }

    @Test
    fun anEntryWithoutARequestIdMakesTheStoreUnhealthyAndKeepsTheFile() {
        val bad = withExtraEntry(goodReceiptFile(), """{"caller":"bots","hash":"h","capability":"communications.send_sms","state":"COMPLETED"}""")
        Files.write(file, bad.toByteArray())
        val reopened = JsonFileReceiptStore(file)
        assertFalse(reopened.healthy)
        assertNotNull(reopened.get("bots", "send-1"))
        assertEquals(1L, keptCopies())
    }

    @Test
    fun anEntryAfterTheDamagedOneIsLostSoItsRepeatCouldNotBeCaught() {
        val good = goodReceiptFile().trimEnd().removePrefix("[").removeSuffix("]")
        Files.write(file, """[{"caller":"bots","request_id":"x","state":"TELEPORTED"},$good]""".toByteArray())
        val reopened = JsonFileReceiptStore(file)
        assertFalse(reopened.healthy, "which is why sends and calls stop")
        assertNull(reopened.get("bots", "send-1"))
        assertEquals(1L, keptCopies())
    }

    @Test
    fun aFileThatIsNotAListIsUnreadableAndKept() {
        goodReceiptFile()
        Files.write(file, """{"caller":"bots","request_id":"send-1"}""".toByteArray())
        val reopened = JsonFileReceiptStore(file)
        assertFalse(reopened.healthy)
        assertNull(reopened.get("bots", "send-1"))
        assertEquals(1L, keptCopies())
    }

    @Test
    fun acknowledgingTheLossAllowsSendsAgainButDoesNotRestoreTheLostReceipts() {
        val good = goodReceiptFile().trimEnd().removePrefix("[").removeSuffix("]")
        Files.write(file, """[{"caller":"bots","request_id":"x","state":"TELEPORTED"},$good]""".toByteArray())
        val reopened = JsonFileReceiptStore(file)
        assertFalse(reopened.healthy)
        reopened.acknowledgeLoss()
        assertTrue(reopened.healthy)
        assertNull(reopened.get("bots", "send-1"), "the lost send is still unknown to the store")
        assertTrue(JsonFileReceiptStore(file).healthy, "the reviewed copy no longer counts as a loss after a restart")
    }
}

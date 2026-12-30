package ai.droidcommand.fleet.worker

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TRAINING_RECEIPT v1 on the phone: the same shared vectors as VictorLinux's Python receiver
 * (copied from fleet/experiments/training_receipt_vectors.json), the coordinator's status reply, and
 * the phone's last-known status. No coordinator, phone or trainer is involved.
 */
class TrainingReceiptTest {
    private fun frame(stage: String, revision: Int, progress: String = "null", run: String = "synthetic-abc123") =
        """{"version":1,"synthetic":true,"run_id":"$run","revision":$revision,"stage":"$stage","progress":$progress}"""

    private fun reply(receipt: String? = null, configured: Boolean = true, extra: String = "") =
        """{"version":1,"configured":$configured,"receipt":${receipt ?: "null"},"read_ms":1000$extra}""".toByteArray()

    @Test
    fun sharedReceiverVectors() {
        val text = javaClass.classLoader.getResource("training_receipt_vectors.json")!!.readText()
        val cases = FleetProtocol.json.parseToJsonElement(text) as JsonArray
        assertTrue(cases.size >= 10, "vectors loaded")
        for (c in cases) {
            c as JsonObject
            val name = (c["name"] as JsonPrimitive).content
            val payload = (c["payload"] as JsonPrimitive).content.toByteArray()
            val expected = (c["expected"] as JsonPrimitive).content
            if (expected == "invalid") {
                assertFailsWith<IllegalArgumentException>(name) { TrainingReceipt.decode(payload) }
                continue
            }
            val prev = (c["previous"] as? JsonPrimitive)?.takeIf { c["previous"] !is JsonNull }?.content
            val prior = prev?.let { TrainingReceipt.decode(it.toByteArray()) }
            val run = (c["expected_run_id"] as JsonPrimitive).content
            assertEquals(expected == "accepted", TrainingReceipt.accepts(prior, TrainingReceipt.decode(payload), run), name)
        }
    }

    @Test
    fun decodesEachStage() {
        assertEquals(TrainingReceipt.Stage.QUEUED, TrainingReceipt.decode(frame("queued", 1).toByteArray()).stage)
        val running = TrainingReceipt.decode(frame("running", 2, """{"done":2,"total":5}""").toByteArray())
        assertEquals(TrainingReceipt.Progress(2, 5), running.progress)
        assertEquals(TrainingReceipt.Stage.COMPLETED, TrainingReceipt.decode(frame("completed", 3, """{"done":1,"total":1}""").toByteArray()).stage)
        assertNull(TrainingReceipt.decode(frame("failed", 3).toByteArray()).progress)
        assertTrue(TrainingReceipt.decode(frame("cancelled", 3).toByteArray()).stage.terminal)
    }

    @Test
    fun failsClosed() {
        val bad = listOf(
            frame("running", 2).dropLast(1) + ""","note":"private text"}""",
            frame("running", 2).replace("\"synthetic\":true", "\"synthetic\":\"true\""),
            frame("running", 2).replace("\"synthetic\":true", "\"synthetic\":false"),
            frame("running", 2, run = "real-run"),
            frame("running", 2, run = "synthetic-UPPER"),
            frame("published", 2),
            frame("running", 0),
            frame("running", 2).replace("\"revision\":2", "\"revision\":2.0"),
            frame("running", 2).replace("\"revision\":2", "\"revision\":true"),
            frame("running", 2).replace("\"revision\":2", "\"revision\":\"2\""),
            frame("running", 2, """{"done":6,"total":5}"""),
            frame("running", 2, """{"done":1}"""),
            frame("queued", 1, """{"done":0,"total":5}"""),
            frame("completed", 3),
            frame("completed", 3, """{"done":4,"total":5}"""),
            """{"stage":"running","stage":"completed"}""",
            frame("running", 2).dropLast(1) + ""","stage":"running"}""",
            frame("running", 2, """{"done":1,"total":5,"done":2}"""),
            "[]",
            "not json",
        )
        for (b in bad) assertFailsWith<IllegalArgumentException>(b) { TrainingReceipt.decode(b.toByteArray()) }
        assertFailsWith<IllegalArgumentException> { TrainingReceipt.decode(ByteArray(TrainingReceipt.MAX_BYTES + 1) { ' '.code.toByte() }) }
        assertFailsWith<IllegalArgumentException> { TrainingReceipt.decode(byteArrayOf('{'.code.toByte(), 0xff.toByte(), '}'.code.toByte())) }
        // An escaped key is the same field.
        assertFailsWith<IllegalArgumentException> { TrainingReceipt.decode(frame("running", 2).dropLast(1).plus(""","\u0073tage":"running"}""").toByteArray()) }
    }

    @Test
    fun acceptsOnlyForwardProgressOnTheSameRun() {
        val q = TrainingReceipt.decode(frame("queued", 1).toByteArray())
        val r = TrainingReceipt.decode(frame("running", 2, """{"done":2,"total":5}""").toByteArray())
        val done = TrainingReceipt.decode(frame("completed", 3, """{"done":5,"total":5}""").toByteArray())
        assertTrue(TrainingReceipt.accepts(null, q, q.runId))
        assertTrue(TrainingReceipt.accepts(q, r, q.runId))
        assertTrue(TrainingReceipt.accepts(r, done, q.runId))
        assertTrue(TrainingReceipt.accepts(r, r, q.runId))
        assertFalse(TrainingReceipt.accepts(done, r, q.runId))
        assertFalse(TrainingReceipt.accepts(r, q.copy(revision = 3), q.runId))
        assertFalse(TrainingReceipt.accepts(r, r.copy(progress = TrainingReceipt.Progress(1, 5), revision = 3), q.runId))
        assertFalse(TrainingReceipt.accepts(r, r.copy(progress = TrainingReceipt.Progress(3, 5)), q.runId))
        assertFalse(TrainingReceipt.accepts(r, done, "synthetic-other"))
    }

    @Test
    fun parsesTheStatusReply() {
        val off = TrainingStatusReply.parse(reply(configured = false))
        assertFalse(off.configured)
        assertNull(off.receipt)
        val none = TrainingStatusReply.parse(reply(extra = ""","reason":"no_receipt_yet""""))
        assertEquals("no_receipt_yet", none.reason)
        val on = TrainingStatusReply.parse(reply(frame("running", 2), extra = ""","updated_ms":900"""))
        assertEquals(TrainingReceipt.Stage.RUNNING, on.receipt?.stage)
        assertEquals(900L, on.updatedMs)
        for (b in listOf(
            reply(extra = ""","reason":"a path /home/me"""),
            reply(extra = ""","path":"/home/me/receipt.jsonl""""),
            reply(frame("running", 2), configured = false),
            reply(frame("running", 2).replace("\"synthetic\":true", "\"synthetic\":false")),
            """{"version":2,"configured":true,"receipt":null,"read_ms":1}""".toByteArray(),
            """{"version":1,"configured":true,"configured":false,"receipt":null,"read_ms":1}""".toByteArray(),
            """{"version":1,"configured":"yes","receipt":null,"read_ms":1}""".toByteArray(),
            """{"version":1,"configured":true,"receipt":null}""".toByteArray(),
        )) assertFailsWith<IllegalArgumentException>(String(b)) { TrainingStatusReply.parse(b) }
    }

    @Test
    fun trackerKeepsLastKnownAndClearsOnANewPairing() {
        val t = TrainingStatusTracker()
        val running = TrainingStatusReply.parse(reply(frame("running", 2, """{"done":2,"total":5}"""), extra = ""","updated_ms":900"""))
        var v = t.update("phone@pc1", running, 1000)
        assertEquals(TrainingReceipt.Stage.RUNNING, v.receipt?.stage)
        assertEquals(1000L, v.checkedMs)
        assertFalse(v.connectionLost)

        v = t.connectionLost("phone@pc1")
        assertTrue(v.connectionLost)
        assertEquals(TrainingReceipt.Stage.RUNNING, v.receipt?.stage) // last known, labeled
        assertEquals(1000L, v.checkedMs)

        // An older revision of the same run is not shown; the last accepted one stays.
        v = t.update("phone@pc1", TrainingStatusReply.parse(reply(frame("running", 1))), 2000)
        assertTrue(v.keptOlder)
        assertEquals(2, v.receipt?.revision)

        // A new run starts fresh.
        v = t.update("phone@pc1", TrainingStatusReply.parse(reply(frame("queued", 1, run = "synthetic-new1"))), 3000)
        assertEquals("synthetic-new1", v.receipt?.runId)
        assertFalse(v.keptOlder)

        // Another PC or a re-pair never inherits this pairing's receipt.
        v = t.connectionLost("phone@pc2")
        assertNull(v.receipt)
        assertTrue(v.connectionLost)
        assertNull(t.clear().receipt)
    }

    @Test
    fun noReceiptReplyClearsTheShownReceipt() {
        val t = TrainingStatusTracker()
        t.update("p", TrainingStatusReply.parse(reply(frame("running", 2))), 1)
        val v = t.update("p", TrainingStatusReply.parse(reply(extra = ""","reason":"invalid"""")), 2)
        assertNull(v.receipt)
        assertEquals("invalid", v.reason)
        assertNotNull(v.checkedMs)
    }
}

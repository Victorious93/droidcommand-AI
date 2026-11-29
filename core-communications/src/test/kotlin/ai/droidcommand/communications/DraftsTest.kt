package ai.droidcommand.communications

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DraftsTest {
    private class FakeArchive : ArchiveChannel {
        val calls = CopyOnWriteArrayList<String>()
        var shared = mutableListOf("c1")
        var down: ArchiveAnswer? = null
        var messages = mutableMapOf<String, MutableList<JsonObject>>()

        override fun call(operation: String, params: JsonObject): ArchiveAnswer {
            calls.add(operation)
            down?.let { return it }
            return when (operation) {
                ArchiveWire.LIST -> ArchiveAnswer.Ok(buildJsonObject { put("conversations", JsonArray(shared.map { s -> buildJsonObject { put("id", s) } })) })
                ArchiveWire.READ -> {
                    val conv = (params["conversation"] as JsonPrimitive).content
                    ArchiveAnswer.Ok(buildJsonObject { put("messages", JsonArray(messages[conv].orEmpty())) })
                }
                else -> ArchiveAnswer.Failed("unexpected $operation")
            }
        }
    }

    private fun msg(id: Int, ts: Long, origin: String = "live", dir: String = "in", body: String = "hi") =
        buildJsonObject {
            put("id", id)
            put("ts", ts)
            put("origin", origin)
            put("direction", dir)
            put("body", body)
        }

    private var now = 10_000L
    private val pool = Executors.newFixedThreadPool(4)
    private val rig = Rig()
    private val archive = FakeArchive()
    private val delivered = CopyOnWriteArrayList<String>()

    @AfterTest fun stop() {
        pool.shutdownNow()
    }

    private class Sys(val inbox: DraftInbox, val orch: ConversationOrchestrator, val poller: ArchivePoller)

    private fun sys(store: DraftStore = InMemoryDraftStore(), stopped: () -> Boolean = { false }): Sys {
        val inbox = DraftInbox(store, { now })
        val orch = ConversationOrchestrator(pool, 2, DraftTurnEngine(ReplyService(rig.model), rig.backend, inbox, stopped), { c, t -> delivered.add("$c:$t") })
        return Sys(inbox, orch, ArchivePoller(archive, inbox, orch, stopped))
    }

    private fun settle(s: Sys, n: Long) {
        val end = System.currentTimeMillis() + 5_000
        while (s.orch.handled.get() < n && System.currentTimeMillis() < end) Thread.sleep(5)
        Thread.sleep(20)
    }

    @Test fun `nothing is polled until the owner enables a conversation`() {
        val s = sys()
        archive.messages["c1"] = mutableListOf(msg(1, 20_000))
        assertEquals(PollReport(), s.poller.poll())
        assertTrue(archive.calls.isEmpty())
    }

    @Test fun `enabling never replies to what was already there, imported history never counts`() {
        val s = sys()
        archive.messages["c1"] = mutableListOf(msg(1, 9_000), msg(2, 20_000, origin = "import"), msg(3, 20_000, dir = "out"), msg(4, 20_000))
        s.inbox.enable("c1") // enabledAt = 10_000
        val r = s.poller.poll()
        settle(s, 1)
        assertEquals(1, r.submitted)
        assertEquals(3, r.skipped)
        assertEquals(listOf("m4"), s.inbox.drafts().map { it.messageId })
    }

    @Test fun `a draft waits for the owner and nothing is ever sent or delivered`() {
        val s = sys()
        s.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000, body = "dinner friday?"))
        s.poller.poll()
        settle(s, 1)
        val d = s.inbox.pending().single()
        assertEquals("sounds good, see u there", d.text)
        assertTrue(delivered.isEmpty(), "the orchestrator delivered a reply")
        assertTrue(rig.backend.calls.isEmpty(), "a gateway call was made")
    }

    @Test fun `a message is drafted once, also after a restart`() {
        val f = Files.createTempDirectory("drafts").resolve("drafts.json").toFile()
        val a = sys(JsonFileDraftStore(f))
        a.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        a.poller.poll()
        a.poller.poll()
        settle(a, 1)
        assertEquals(1, a.inbox.drafts().size)
        val b = sys(JsonFileDraftStore(f)) // new process: empty orchestrator, state from disk
        val r = b.poller.poll()
        Thread.sleep(50)
        assertEquals(0, r.submitted)
        assertEquals(1, b.inbox.drafts().size)
        assertEquals(1, rig.model.prompts.size)
    }

    @Test fun `emergency stop halts polling and drafting`() {
        var stop = true
        val s = sys(stopped = { stop })
        s.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        assertTrue(s.poller.poll().stopped)
        assertTrue(archive.calls.isEmpty())
        stop = false
        s.poller.poll()
        settle(s, 1)
        assertEquals(1, s.inbox.drafts().size)
    }

    @Test fun `an unreachable VictorSMS is reported not thrown`() {
        val s = sys()
        s.inbox.enable("c1")
        archive.down = ArchiveAnswer.Unavailable("VictorSMS is not paired")
        assertEquals("VictorSMS is not paired", s.poller.poll().unavailable)
        archive.down = ArchiveAnswer.Refused("permission_denied", "no grant")
        assertTrue(s.poller.poll().unavailable!!.contains("refused"))
    }

    @Test fun `a conversation the owner stopped sharing is reported and skipped`() {
        val s = sys()
        s.inbox.enable("c1")
        archive.shared = mutableListOf()
        val r = s.poller.poll()
        assertEquals(1, r.problems.size)
        assertEquals(0, r.submitted)
    }

    @Test fun `a model failure becomes a visible failed entry, not a silent gap`() {
        val s = sys()
        s.inbox.enable("c1")
        rig.model.reply = { ModelResult.Failure("model offline") }
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        s.poller.poll()
        settle(s, 1)
        val d = s.inbox.drafts().single()
        assertEquals("failed", d.state)
        assertTrue(d.text.contains("model offline"))
        assertTrue(s.inbox.pending().isEmpty())
    }

    @Test fun `disabled conversations are not polled and dismissing works`() {
        val s = sys()
        s.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        s.poller.poll()
        settle(s, 1)
        val id = s.inbox.pending().single().id
        assertTrue(s.inbox.dismiss(id))
        assertTrue(s.inbox.pending().isEmpty())
        s.inbox.disable("c1")
        archive.calls.clear()
        s.poller.poll()
        assertTrue(archive.calls.isEmpty())
    }

    @Test fun `draft identifiers remain unique after reaching the cap at the same clock tick`() {
        val inbox = DraftInbox(clock = { now }, draftCap = 2)
        val ids = (1..10).map { inbox.add("c1", "m$it", "draft", null).id }
        assertEquals(10, ids.toSet().size)
        assertEquals(ids.takeLast(2), inbox.drafts().map { it.id })
    }

    @Test fun `queued work cannot draft after its conversation is disabled`() {
        val inbox = DraftInbox(clock = { now })
        inbox.enable("c1")
        inbox.disable("c1")
        val engine = DraftTurnEngine(ReplyService(rig.model), rig.backend, inbox)
        engine.run(TurnScope("c1", emptyList(), InboundMessage("c1", "m7", "hi", 20_000)))
        assertTrue(rig.model.prompts.isEmpty())
        assertTrue(inbox.drafts().isEmpty())
    }

    @Test fun `revocation during inference discards the generated draft`() {
        val s = sys()
        s.inbox.enable("c1")
        rig.model.reply = {
            s.inbox.disable("c1")
            ModelResult.Failure("discard this result")
        }
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        s.poller.poll()
        settle(s, 1)
        assertTrue(s.inbox.drafts().isEmpty())
        assertTrue(!s.inbox.isHandled("c1", "m7"))
    }

    @Test fun `new consent does not authorize old messages and duplicate writes are refused`() {
        val inbox = DraftInbox(clock = { now })
        inbox.enable("c1")
        inbox.disable("c1")
        now = 30_000
        inbox.enable("c1")
        assertEquals(null, inbox.addIfEligible("c1", "m1", 20_000, "old", null))
        assertTrue(inbox.addIfEligible("c1", "m2", 40_000, "new", null) != null)
        assertEquals(null, inbox.addIfEligible("c1", "m2", 40_000, "duplicate", null))
        assertEquals(1, inbox.drafts().size)
    }

    @Test fun `owner enabled 20 50 and 100 live archives produce isolated review drafts with shared inference`() {
        for (count in listOf(20, 50, 100)) {
            val source = FakeArchive()
            val ids = (1..count).map { "contact-" + it.toString().padStart(3, '0') }
            source.shared = ids.toMutableList()
            val inbox = DraftInbox(clock = { now })
            for (id in ids) {
                inbox.enable(id)
                // Message IDs deliberately overlap across all archives. Historical imports must never generate replies.
                source.messages[id] = mutableListOf(msg(1, 20_000, origin = "import"), msg(2, 20_001, body = "Message for $id"))
            }
            val contextCalls = CopyOnWriteArrayList<String>()
            val prompts = CopyOnWriteArrayList<String>()
            val backend = object : CommsBackend {
                override fun availability(capability: String): String? = null
                override fun call(capability: String, args: Map<String, String>, ctx: BackendContext): BackendResult =
                    error("Draft-only mode must not execute a communications tool")

                override fun context(conversation: String, query: String, maxChars: Int): ConversationContext {
                    contextCalls.add(conversation)
                    return ConversationContext(
                        messages = listOf(CtxMessage(false, "Context marker $conversation", 20_001, false)),
                        facts = emptyList(),
                        summary = null,
                        ownerExamples = emptyList(),
                    )
                }
            }
            val model = object : ReplyModel {
                override fun generate(feature: String, prompt: String): ModelResult {
                    prompts.add(prompt)
                    val markers = ids.filter { prompt.contains("Context marker $it") }
                    check(markers.size == 1) { "Conversation context crossed an archive boundary" }
                    return ModelResult.Text("reply for " + markers.single())
                }
            }
            val output = CopyOnWriteArrayList<String>()
            val orch = ConversationOrchestrator(pool, 2, DraftTurnEngine(ReplyService(model), backend, inbox), { c, t -> output.add("$c:$t") })
            val poller = ArchivePoller(source, inbox, orch)
            val report = poller.poll()
            assertEquals(count, report.submitted)
            assertEquals(count, report.skipped)
            assertTrue(orch.awaitProcessed(count.toLong(), 15_000))
            val pending = inbox.pending()
            assertEquals(count, pending.size)
            assertEquals(ids.toSet(), contextCalls.toSet())
            assertEquals(count, contextCalls.size)
            assertEquals(count, prompts.size)
            assertTrue(pending.all { it.messageId == "m2" && it.text == "reply for " + it.conversation })
            assertTrue(orch.maxConcurrent.get() <= 2)
            assertTrue(output.isEmpty())
            assertEquals(0, poller.poll().submitted)
        }
    }

    @Test fun `poller follows archive pages and queues oldest first after consent`() {
        val inbox = DraftInbox(clock = { now })
        inbox.enable("c1")
        val cursors = ArrayList<Long?>()
        val source = object : ArchiveChannel {
            override fun call(operation: String, params: JsonObject): ArchiveAnswer {
                if (operation == ArchiveWire.LIST) return archive.call(operation, params)
                val before = (params["before_ts"] as? JsonPrimitive)?.content?.toLongOrNull()
                cursors.add(before)
                val (rows, next) = when (before) {
                    null -> listOf(msg(4, 20_004), msg(5, 20_005)) to 20_004L
                    20_004L -> listOf(msg(2, 20_002), msg(3, 20_003)) to 20_002L
                    else -> listOf(msg(1, 9_000)) to null
                }
                return ArchiveAnswer.Ok(
                    buildJsonObject {
                        put("messages", JsonArray(rows))
                        put("has_more", next != null)
                        next?.let { put("next_before_ts", it) }
                    },
                )
            }
        }
        val processed = CopyOnWriteArrayList<String>()
        val orch = ConversationOrchestrator(pool, 1, {
            processed.add(it.message.messageId)
            TurnResult(null)
        }, { _, _ -> })
        val report = ArchivePoller(source, inbox, orch, pageSize = 2).poll()
        assertEquals(4, report.submitted)
        assertEquals(1, report.skipped)
        assertTrue(report.problems.isEmpty())
        assertEquals(listOf(null, 20_004L, 20_002L), cursors)
        assertTrue(orch.awaitProcessed(4, 5_000))
        assertEquals(listOf("m2", "m3", "m4", "m5"), processed.toList())
    }

    @Test fun `invalid cursor fails closed rather than drafting a partial backlog`() {
        val inbox = DraftInbox(clock = { now })
        inbox.enable("c1")
        val source = object : ArchiveChannel {
            override fun call(operation: String, params: JsonObject): ArchiveAnswer {
                if (operation == ArchiveWire.LIST) return archive.call(operation, params)
                return ArchiveAnswer.Ok(
                    buildJsonObject {
                        put("messages", JsonArray(listOf(msg(2, 20_000))))
                        put("has_more", true)
                        put("next_before_ts", 20_001L)
                    },
                )
            }
        }
        val orch = ConversationOrchestrator(pool, 1, { error("Incomplete scan must not generate drafts") }, { _, _ -> })
        val report = ArchivePoller(source, inbox, orch).poll()
        assertEquals(0, report.submitted)
        assertTrue(report.problems.any { it.contains("Invalid archive cursor") })
    }

    @Test fun `queued drafts target their own incoming message not the newest one`() {
        val s = sys()
        s.inbox.enable("c1")
        rig.backend.context = ConversationContext(
            messages = listOf(CtxMessage(false, "later question", 20_002, false)),
            facts = emptyList(),
            summary = null,
            ownerExamples = emptyList(),
        )
        rig.model.reply = { prompt ->
            ModelResult.Text(if (prompt.contains("\"target\":true,\"text\":\"first question\"")) "first reply" else "second reply")
        }
        archive.messages["c1"] = mutableListOf(msg(1, 20_001, body = "first question"), msg(2, 20_002, body = "later question"))
        assertEquals(2, s.poller.poll().submitted)
        assertTrue(s.orch.awaitProcessed(2, 5_000))
        assertEquals(listOf("first reply", "second reply"), s.inbox.pending().map { it.text })
        val first = rig.model.prompts.first().second
        assertTrue(first.contains("\"target\":true"))
        assertTrue(!first.contains("later question"))
        assertTrue(first.substringAfter("<<<DATA\n").contains("first question"))
    }

    @Test fun `a target from another conversation is refused before inference`() {
        val result = ReplyService(rig.model).generateReply(
            mapOf("conversation" to "c1"),
            null,
            rig.backend,
            target = InboundMessage("c2", "m1", "private other conversation", 20_000),
        )
        assertTrue(result is BackendResult.Refused)
        assertTrue(rig.model.prompts.isEmpty())
    }

    @Test fun `emergency stop during inference permits a fresh poll after release without restarting`() {
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val s = sys(stopped = stopped::get)
        s.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        rig.model.reply = {
            stopped.set(true)
            ModelResult.Text("discarded while stopped")
        }
        assertEquals(1, s.poller.poll().submitted)
        assertTrue(s.orch.awaitProcessed(1, 5_000))
        assertTrue(s.inbox.drafts().isEmpty())
        assertTrue(!s.inbox.isHandled("c1", "m7"))
        assertTrue(s.poller.poll().stopped)
        stopped.set(false)
        rig.model.reply = { ModelResult.Text("fresh reply") }
        assertEquals(1, s.poller.poll().submitted)
        assertTrue(s.orch.awaitProcessed(2, 5_000))
        assertEquals("fresh reply", s.inbox.pending().single().text)
        assertEquals(0, s.poller.poll().submitted)
        assertTrue(delivered.isEmpty())
    }

    @Test fun `failed inbox write leaves no phantom handled record and can recover on a later poll`() {
        val durable = InMemoryDraftStore()
        val failWrite = java.util.concurrent.atomic.AtomicBoolean(false)
        val store = object : DraftStore {
            override fun load() = durable.load()

            override fun save(state: DraftState) {
                if (failWrite.get()) throw java.io.IOException("storage unavailable")
                durable.save(state)
            }
        }
        val s = sys(store)
        s.inbox.enable("c1")
        archive.messages["c1"] = mutableListOf(msg(7, 20_000))
        failWrite.set(true)
        assertEquals(1, s.poller.poll().submitted)
        assertTrue(s.orch.awaitProcessed(1, 5_000))
        assertTrue(s.inbox.drafts().isEmpty())
        assertTrue(!s.inbox.isHandled("c1", "m7"))
        assertTrue(durable.load().handled.isEmpty())
        failWrite.set(false)
        assertEquals(1, s.poller.poll().submitted)
        assertTrue(s.orch.awaitProcessed(2, 5_000))
        assertEquals(1, s.inbox.pending().size)
        assertEquals(1, DraftInbox(store).pending().size)
        assertEquals(0, s.poller.poll().submitted)
        assertTrue(delivered.isEmpty())
    }
}

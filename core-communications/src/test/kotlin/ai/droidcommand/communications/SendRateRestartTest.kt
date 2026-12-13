package ai.droidcommand.communications

import ai.droidcommand.communications.CommsPermission.ENABLE_AUTO_REPLY
import ai.droidcommand.communications.CommsPermission.READ_CONTACTS
import ai.droidcommand.communications.CommsPermission.SEND_MESSAGES
import ai.droidcommand.security.InMemoryAuditLog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Restarting the app must not reset the per-minute limits. Synthetic, file-backed. */
class SendRateRestartTest {
    private var now = 1_800_000_000_000L
    private var seq = 0
    private val dir = Files.createTempDirectory("comms-rate")
    private val backend = FakeBackend()

    private inner class Instance {
        private val grants = JsonFileGrantStore(dir.resolve("grants.json"))
        private val approvals = ApprovalQueue({ now }, JsonFileApprovalStore(dir.resolve("approvals.json")))
        private val kill = KillSwitch()
        private val broker = CommsBroker(backend, null, grants, approvals, JsonFileReceiptStore(dir.resolve("receipts.json")), kill, InMemoryAuditLog(), { now })
        val admin = CommsAdmin(grants, approvals, kill, { now }) { "g" + (++seq) }

        fun autoSend(): String = call("communications.send_sms", """{"to":"+1 555 010 0101","body":"running late"}""")

        fun call(capability: String, args: String): String {
            val n = ++seq
            val reply = broker.handle(
                "com.victorious.bots",
                """{"v":1,"task":"call","request_id":"rate-send-$n","nonce":"${n.toString(16).padStart(32, '0')}","ts":$now,"expires_at":${now + 60_000},"actor":{"bot_id":"bot-1","mode":"auto"},"capability":"$capability","args":$args}""",
            )
            val json = CommsContract.JSON.parseToJsonElement(reply) as JsonObject
            return json["code"]!!.jsonPrimitive.content
        }
    }

    private fun granted(): Instance = Instance().also {
        it.admin.addGrant("com.victorious.bots", setOf(SEND_MESSAGES, ENABLE_AUTO_REPLY, READ_CONTACTS), botId = "bot-1")
    }

    private val limit = RateLimiter.defaultLimit(CommsRisk.SEND)

    @Test fun aRestartKeepsTheDraftsAndReadsAlreadyCountedThisMinute() {
        val a = granted()
        a.admin.addGrant("com.victorious.bots", setOf(CommsPermission.CREATE_DRAFTS, CommsPermission.READ_MESSAGES), botId = "bot-1")
        fun Instance.draft() = call("communications.create_draft", """{"conversation":"7","body":"hi"}""")
        fun Instance.read() = call("communications.list_conversations", "{}")
        val drafts = RateLimiter.defaultLimit(CommsRisk.DRAFT)
        val reads = RateLimiter.defaultLimit(CommsRisk.READ)
        repeat(drafts) { assertEquals("ok", a.draft()) }
        repeat(reads) { assertEquals("ok", a.read()) }

        now += 1_000
        val b = Instance()
        assertEquals("rate_limited", b.draft())
        assertEquals("rate_limited", b.read())
        assertEquals("ok", b.autoSend()) // each risk has its own count
        assertEquals(drafts + reads + 1, backend.calls.size)

        now += RateLimiter.WINDOW_MS
        assertEquals("ok", Instance().draft())
    }

    @Test fun aRestartKeepsTheSendsAlreadyCountedThisMinute() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.autoSend()) }
        assertEquals("rate_limited", a.autoSend())

        now += 1_000
        assertEquals("rate_limited", Instance().autoSend())
        assertEquals(limit, backend.calls.size)
    }

    @Test fun onlyTheRemainingSlotsAreAvailableAfterARestart() {
        val a = granted()
        repeat(limit - 2) { assertEquals("ok", a.autoSend()) }
        now += 1_000
        val b = Instance()
        repeat(2) { assertEquals("ok", b.autoSend()) }
        assertEquals("rate_limited", b.autoSend())
    }

    @Test fun sendsOlderThanTheWindowDoNotCountAfterARestart() {
        val a = granted()
        repeat(limit) { assertEquals("ok", a.autoSend()) }
        now += RateLimiter.WINDOW_MS
        assertEquals("ok", Instance().autoSend())
    }
}

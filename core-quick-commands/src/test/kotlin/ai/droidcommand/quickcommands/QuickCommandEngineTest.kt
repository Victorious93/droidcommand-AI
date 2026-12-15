package ai.droidcommand.quickcommands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickCommandEngineTest {
    private class FakeAsk(private val reply: String?) : QuickCommandLocalAsk {
        var asked = 0
        override fun available(): Boolean = reply != null
        override fun ask(system: String, user: String): String? {
            asked += 1
            return reply
        }
    }

    private class RecordingAudit(private val accept: Boolean = true) : QuickCommandAudit {
        val kinds = mutableListOf<String>()
        override fun record(kind: String, subject: String, detail: String): Boolean {
            kinds += kind
            return accept
        }
    }

    private fun engine(
        enabled: Boolean = true,
        skip: QuickSkipStore = InMemoryQuickSkipStore(),
        receipts: QuickCommandReceiptStore = InMemoryQuickCommandReceiptStore(),
        audit: QuickCommandAudit = RecordingAudit(),
        ask: QuickCommandLocalAsk = UnavailableLocalAsk,
        runOk: Boolean = true,
        ran: MutableList<String> = mutableListOf(),
    ): QuickCommandEngine = QuickCommandEngine(
        skipStore = skip,
        receipts = receipts,
        audit = audit,
        runner = QuickActionRunner { match ->
            ran += match.action.id
            QuickRunResult(runOk, if (runOk) "ok:${match.action.id}" else "failed")
        },
        enabled = { enabled },
        localAsk = ask,
        clock = { 1L },
    )

    @Test
    fun `off switch does not match or ask a model`() {
        val ask = FakeAsk("""{"name":"flashlight_on"}""")
        val result = engine(enabled = false, ask = ask).interpret("turn on the flashlight")
        assertIs<QuickInterpret.Disabled>(result)
        assertEquals(0, ask.asked)
    }

    @Test
    fun `rules hit before a local model and unknown phrases miss`() {
        val ask = FakeAsk("""{"name":"volume_up"}""")
        val on = engine(ask = ask)
        val matched = on.interpret("turn on the flashlight")
        assertIs<QuickInterpret.Matched>(matched)
        assertEquals(QuickActions.FLASHLIGHT_ON.id, matched.match.action.id)
        assertEquals(QuickMatchSource.RULES, matched.match.source)
        assertEquals(0, ask.asked)
        assertIs<QuickInterpret.NoMatch>(on.interpret("send a text"))
        assertEquals(0, ask.asked)
    }

    @Test
    fun `layer 2 fills a miss from an on-phone model and never invents sms`() {
        val ask = FakeAsk("""{"name":"battery_status"}""")
        val hit = engine(ask = ask).interpret("power left")
        assertIs<QuickInterpret.Matched>(hit)
        assertEquals(QuickActions.BATTERY_STATUS.id, hit.match.action.id)
        assertEquals(QuickMatchSource.LOCAL_MODEL, hit.match.source)
        assertEquals(1, ask.asked)
        val refuse = engine(ask = FakeAsk("""{"name":"send_sms"}""")).interpret("power left")
        assertIs<QuickInterpret.NoMatch>(refuse)
    }

    @Test
    fun `every match needs a confirm tap unless skip was stored for a harmless action`() {
        val skip = InMemoryQuickSkipStore()
        val e = engine(skip = skip)
        val flashlight = (e.interpret("flashlight on") as QuickInterpret.Matched).match
        val needs = e.decide(flashlight)
        assertIs<QuickDecision.NeedsConfirm>(needs)
        assertTrue(needs.showSkipOption)
        val approved = e.approve(flashlight, skipThisHarmless = true)
        assertIs<QuickDecision.ReadyToRun>(approved)
        assertFalse(approved.skippedConfirm)
        val second = e.decide(flashlight)
        assertIs<QuickDecision.ReadyToRun>(second)
        assertTrue(second.skippedConfirm)
        val dnd = (e.interpret("dnd") as QuickInterpret.Matched).match
        assertFalse(dnd.action.allowsSkip)
        val dndNeeds = e.decide(dnd)
        assertIs<QuickDecision.NeedsConfirm>(dndNeeds)
        assertFalse(dndNeeds.showSkipOption)
        e.approve(dnd, skipThisHarmless = true)
        val dndAgain = e.decide(dnd)
        assertIs<QuickDecision.NeedsConfirm>(dndAgain)
    }

    @Test
    fun `deny does not run and is written to the audit log and receipts`() {
        val audit = RecordingAudit()
        val receipts = InMemoryQuickCommandReceiptStore()
        val ran = mutableListOf<String>()
        val e = engine(audit = audit, receipts = receipts, ran = ran)
        val match = (e.interpret("volume down") as QuickInterpret.Matched).match
        val denied = e.deny(match)
        assertIs<QuickDecision.Denied>(denied)
        assertTrue(ran.isEmpty())
        assertEquals(listOf("APPROVAL_DENIED"), audit.kinds)
        assertEquals("denied", receipts.all().single().outcome)
    }

    @Test
    fun `run after confirm logs and invokes the runner`() {
        val audit = RecordingAudit()
        val receipts = InMemoryQuickCommandReceiptStore()
        val ran = mutableListOf<String>()
        val e = engine(audit = audit, receipts = receipts, ran = ran)
        val match = (e.interpret("battery") as QuickInterpret.Matched).match
        val ready = e.approve(match, skipThisHarmless = false) as QuickDecision.ReadyToRun
        val result = e.run(ready)
        assertTrue(result.ok)
        assertEquals(listOf(QuickActions.BATTERY_STATUS.id), ran)
        assertEquals(listOf("APPROVAL_APPROVED", "ACCESS_GRANTED"), audit.kinds)
        val receipt = receipts.all().single()
        assertEquals("ran", receipt.outcome)
        assertTrue(receipt.confirmed)
        assertFalse(receipt.skippedConfirm)
    }

    @Test
    fun `a full audit log refuses to run`() {
        val ran = mutableListOf<String>()
        val e = engine(audit = RecordingAudit(accept = false), ran = ran)
        val match = (e.interpret("mute") as QuickInterpret.Matched).match
        val result = e.run(e.approve(match, skipThisHarmless = false) as QuickDecision.ReadyToRun)
        assertFalse(result.ok)
        assertTrue(ran.isEmpty())
        assertTrue(result.message.contains("activity log", ignoreCase = true))
    }

    @Test
    fun `submit returns no decision when the phrase misses`() {
        val (interpreted, decision) = engine().submit("send a text")
        assertIs<QuickInterpret.NoMatch>(interpreted)
        assertNull(decision)
    }

    @Test
    fun `skip store ignores confirm-always ids and clear wipes harmless skips`() {
        val skip = InMemoryQuickSkipStore()
        skip.remember(QuickActions.DND_ON.id)
        assertFalse(skip.skips(QuickActions.DND_ON.id))
        skip.remember(QuickActions.FLASHLIGHT_ON.id)
        assertTrue(skip.skips(QuickActions.FLASHLIGHT_ON.id))
        skip.clear()
        assertFalse(skip.skips(QuickActions.FLASHLIGHT_ON.id))
    }
}

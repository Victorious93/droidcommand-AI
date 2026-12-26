package ai.droidcommand.screen.agentbridge

import ai.droidcommand.screen.supervised.CaptureResult
import ai.droidcommand.screen.supervised.InMemorySupervisedStepLog
import ai.droidcommand.screen.supervised.PendingStep
import ai.droidcommand.screen.supervised.PerformResult
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.UiDumpParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhoneAgentBridgeTest {
    private var on = true
    private var now = 1_000_000L

    private fun screen(pkg: String, vararg buttons: String, extra: String = "") = UiDumpParser.parse(
        buildString {
            append("<hierarchy><node package=\"$pkg\" class=\"android.widget.FrameLayout\" bounds=\"[0,0][1000,2000]\">")
            buttons.forEachIndexed { i, label ->
                val top = 100 + i * 100
                append("<node text=\"$label\" clickable=\"true\" class=\"android.widget.Button\" package=\"$pkg\" bounds=\"[10,$top][500,${top + 80}]\"/>")
            }
            append(extra)
            append("</node></hierarchy>")
        },
    )

    private val notes = screen("com.example.notes", "New note", "Search")

    private class FakePhone(var screens: MutableList<ScreenObservation>) : PhoneScreenAccess {
        var available = true
        val performed = mutableListOf<PhoneAction>()
        var reads = 0
        override fun isAvailable() = available
        override fun unavailableMessage() = "no backend"
        override fun capture(): CaptureResult {
            reads++
            val s = if (screens.size > 1) screens.removeAt(0) else screens.first()
            return CaptureResult.Ok(s)
        }
        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
            performed += action
            return PerformResult.Ok("done")
        }
    }

    private class FakeOwner : OwnerApprover {
        var session = OwnerAnswer.ALLOWED
        var step = OwnerAnswer.ALLOWED
        val sessionAsks = mutableListOf<String>()
        val stepAsks = mutableListOf<PendingStep>()
        override fun approveSession(client: String, timeoutMs: Long): OwnerAnswer {
            sessionAsks += client
            return session
        }
        override fun approveStep(client: String, step: PendingStep, timeoutMs: Long): OwnerAnswer {
            stepAsks += step
            return this.step
        }
    }

    private val phone = FakePhone(mutableListOf(notes))
    private val owner = FakeOwner()
    private val log = InMemorySupervisedStepLog()
    private val bridge = PhoneAgentBridge({ on }, phone, owner, log, nowMs = { now }, settleMs = 0, sleep = {})

    private fun idOf(obs: ScreenObservation, label: String) = obs.elements.first { it.text == label }.id

    @Test
    fun `switch off refuses everything and asks the owner nothing`() {
        on = false
        val r = bridge.readScreen("claude-code")
        assertTrue(r.refused)
        assertTrue(r.text.contains("off"))
        assertTrue(owner.sessionAsks.isEmpty())
        assertEquals(0, phone.reads)
    }

    @Test
    fun `first read asks the owner for the session, and a Deny reads nothing`() {
        owner.session = OwnerAnswer.DENIED
        val r = bridge.readScreen("claude-code")
        assertTrue(r.refused)
        assertEquals(listOf("claude-code"), owner.sessionAsks)
        assertEquals(0, phone.reads)
    }

    @Test
    fun `an allowed session shows the labelled screen and asks only once`() {
        val first = bridge.readScreen("claude-code")
        assertFalse(first.refused)
        assertTrue(first.text.contains("New note"))
        bridge.readScreen("claude-code")
        assertEquals(1, owner.sessionAsks.size)
    }

    @Test
    fun `a step runs only after the owner's Allow, on the element matched again after the Allow`() {
        bridge.readScreen("claude-code")
        val r = bridge.act("claude-code", mapOf("action" to "tap", "element" to idOf(notes, "New note").toString(), "reason" to "start a note"))
        assertFalse(r.refused, r.text)
        assertEquals(1, owner.stepAsks.size)
        val tap = assertIs<PhoneAction.Tap>(phone.performed.single())
        assertEquals(idOf(notes, "New note"), tap.elementId)
        assertEquals("allowed", log.all().single().approval)
    }

    @Test
    fun `Deny and no answer run nothing and are logged`() {
        bridge.readScreen("claude-code")
        owner.step = OwnerAnswer.DENIED
        val denied = bridge.act("claude-code", mapOf("action" to "back", "reason" to "x"))
        assertTrue(denied.refused)
        bridge.readScreen("claude-code")
        owner.step = OwnerAnswer.TIMED_OUT
        val silent = bridge.act("claude-code", mapOf("action" to "back", "reason" to "x"))
        assertTrue(silent.refused)
        assertEquals(2, owner.sessionAsks.size) // the Deny ended the first session
        assertTrue(phone.performed.isEmpty())
        assertEquals(listOf("denied", "timed_out"), log.all().map { it.approval })
    }

    @Test
    fun `a step needs a fresh read and each read covers one step`() {
        assertTrue(bridge.act("claude-code", mapOf("action" to "back", "reason" to "x")).refused) // no session
        bridge.readScreen("claude-code")
        assertFalse(bridge.act("claude-code", mapOf("action" to "back", "reason" to "x")).refused)
        assertTrue(bridge.act("claude-code", mapOf("action" to "back", "reason" to "x")).refused)
        bridge.readScreen("claude-code")
        now += 60_000 // older than one step's timeout
        assertTrue(bridge.act("claude-code", mapOf("action" to "back", "reason" to "x")).refused)
        assertEquals(1, phone.performed.size)
    }

    @Test
    fun `hand-back screens are not shown to the agent`() {
        val pay = screen("com.example.shop", "Pay now")
        phone.screens = mutableListOf(pay)
        val r = bridge.readScreen("claude-code")
        assertTrue(r.refused)
        assertFalse(r.text.contains("Pay now"))
        assertTrue(owner.stepAsks.isEmpty())
    }

    @Test
    fun `a password field on screen hides the screen`() {
        val login = screen(
            "com.example.mail",
            "Next",
            extra = "<node text=\"\" password=\"true\" class=\"android.widget.EditText\" package=\"com.example.mail\" bounds=\"[0,500][900,600]\"/>",
        )
        phone.screens = mutableListOf(login)
        assertTrue(bridge.readScreen("claude-code").refused)
    }

    @Test
    fun `typing a card number is refused before the owner is asked`() {
        bridge.readScreen("claude-code")
        val r = bridge.act("claude-code", mapOf("action" to "type", "text" to "4111 1111 1111 1111", "reason" to "x"))
        assertTrue(r.refused)
        assertTrue(owner.stepAsks.isEmpty())
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `when the planned screen does not come back after the Allow, nothing runs`() {
        val other = screen("com.example.other", "Elsewhere")
        phone.screens = mutableListOf(notes, other)
        bridge.readScreen("claude-code")
        val r = bridge.act("claude-code", mapOf("action" to "tap", "element" to idOf(notes, "Search").toString(), "reason" to "x"))
        assertTrue(r.refused)
        assertTrue(r.text.contains("changed"))
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `when the tapped element is gone after the Allow, nothing runs`() {
        val moved = screen("com.example.notes", "New note")
        phone.screens = mutableListOf(notes, moved)
        bridge.readScreen("claude-code")
        val r = bridge.act("claude-code", mapOf("action" to "tap", "element" to idOf(notes, "Search").toString(), "reason" to "x"))
        assertTrue(r.refused)
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `a different client name needs its own Allow, and phone_end closes the session`() {
        bridge.readScreen("claude-code")
        bridge.readScreen("codex")
        assertEquals(listOf("claude-code", "codex"), owner.sessionAsks)
        bridge.end()
        bridge.readScreen("codex")
        assertEquals(3, owner.sessionAsks.size)
    }

    @Test
    fun `an idle session expires`() {
        bridge.readScreen("claude-code")
        now += PhoneAgentBridge.SESSION_IDLE_MS + 1
        bridge.readScreen("claude-code")
        assertEquals(2, owner.sessionAsks.size)
    }

    @Test
    fun `done closes the session without running anything`() {
        bridge.readScreen("claude-code")
        val r = bridge.act("claude-code", mapOf("action" to "done", "reason" to "finished"))
        assertFalse(r.refused)
        assertTrue(phone.performed.isEmpty())
        assertTrue(bridge.act("claude-code", mapOf("action" to "back", "reason" to "x")).refused)
    }

    @Test
    fun `no screen backend is reported without asking the owner`() {
        phone.available = false
        val r = bridge.readScreen("claude-code")
        assertTrue(r.refused)
        assertEquals("no backend", r.text)
        assertTrue(owner.sessionAsks.isEmpty())
    }

    @Test
    fun `client names from the network are trimmed to something safe to show`() {
        assertEquals("claude-code", PhoneAgentBridge.cleanClient("claude-code"))
        assertEquals("badnamescript", PhoneAgentBridge.cleanClient("bad\nname<script>"))
        assertEquals("A coding agent", PhoneAgentBridge.cleanClient("\u0000\u0001"))
        assertEquals(40, PhoneAgentBridge.cleanClient("x".repeat(100)).length)
    }

    @Test
    fun `DroidCommand's own screen is never shown, and the approval card closing is waited out`() {
        val own = screen("ai.droidcommand.app", "Save key")
        phone.screens = mutableListOf(own)
        val r = bridge.readScreen("claude-code")
        assertTrue(r.refused)
        assertFalse(r.text.contains("Save key"))

        var t = 0L
        val settling = PhoneAgentBridge({ true }, FakePhone(mutableListOf(own, own, notes)), owner, nowMs = { t }, settleMs = 1_000, sleep = { t += it })
        val read = settling.readScreen("claude-code")
        assertFalse(read.refused, read.text)
        assertTrue(read.text.contains("New note"))
    }

    @Test
    fun `revocation while waiting for an approval invalidates the answer and session`() {
        lateinit var host: PhoneAgentBridge
        val revoking = object : OwnerApprover by owner {
            override fun approveStep(client: String, step: PendingStep, timeoutMs: Long): OwnerAnswer {
                host.revoke()
                return OwnerAnswer.ALLOWED
            }
        }
        host = PhoneAgentBridge({ true }, phone, revoking, nowMs = { now })
        assertFalse(host.readScreen("test").refused)
        assertTrue(host.act("test", mapOf("action" to "home")).refused)
        assertTrue(phone.performed.isEmpty())
        assertFalse(host.sessionActive())
    }

    @Test
    fun `stop while an approval is open and just before dispatch runs nothing`() {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        lateinit var host: PhoneAgentBridge
        val stopping = object : OwnerApprover by owner {
            override fun approveStep(client: String, step: PendingStep, timeoutMs: Long): OwnerAnswer {
                cancelled.set(true)
                return OwnerAnswer.ALLOWED
            }
        }
        host = PhoneAgentBridge(
            { on },
            phone,
            stopping,
            log,
            nowMs = { now },
            settleMs = 0,
            sleep = {},
            stopped = { cancelled.get() },
        )
        assertFalse(host.readScreen("claude-code").refused)
        val r = host.act(
            "claude-code",
            mapOf("action" to "tap", "element" to idOf(notes, "New note").toString(), "reason" to "start a note"),
        )
        assertTrue(r.refused)
        assertTrue(r.text.contains("stopped", ignoreCase = true))
        assertTrue(phone.performed.isEmpty())
        assertFalse(r.text.contains("New note"))
    }

    @Test
    fun `a refused screen read drops the preceding snapshot`() {
        assertFalse(bridge.readScreen("test").refused)
        phone.screens = mutableListOf(screen("com.example.shop", "Pay now"))
        assertTrue(bridge.readScreen("test").refused)
        phone.screens = mutableListOf(notes)
        assertTrue(bridge.act("test", mapOf("action" to "back")).refused)
        assertTrue(owner.stepAsks.isEmpty())
    }

    @Test
    fun `MCP screen text never includes synthetic tokens cards or screenshot paths`() {
        val dirty = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.notes" class="android.widget.FrameLayout" bounds="[0,0][1000,2000]">
                <node text="New note" clickable="true" class="android.widget.Button" package="com.example.notes" bounds="[10,100][500,180]"/>
                <node text="Bearer abcdefghijklmnopqrstuv" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[10,200][500,280]"/>
                <node text="4111111111111111" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[10,300][500,380]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        ).copy(screenshotPath = "/cache/mcp.png")
        phone.screens = mutableListOf(dirty)
        val r = bridge.readScreen("claude-code")
        assertFalse(r.refused, r.text)
        for (secret in listOf("abcdefghijklmnopqrstuv", "4111111111111111", "/cache/mcp.png")) {
            assertFalse(secret in r.text, "leaked $secret in: ${r.text}")
        }
        assertTrue("New note" in r.text)
        assertTrue(r.text.contains("omitted for privacy") || r.text.contains("[redacted]") || r.text.contains("[private]"))
    }
}

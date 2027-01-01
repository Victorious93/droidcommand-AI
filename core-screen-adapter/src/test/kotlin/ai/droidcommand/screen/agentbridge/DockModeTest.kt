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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DockModeTest {
    private var switch = true
    private var cable = DockCable(powered = true, computerLink = true)

    private class FakePanel : DockPanel {
        override var dark = false
        override var awake = false
        var works = true
        override fun setPanel(on: Boolean): Boolean {
            if (works) dark = !on
            return works
        }
        override fun stayAwake(): Boolean {
            if (works) awake = true
            return works
        }
        override fun release() {
            awake = false
        }
    }

    private val panel = FakePanel()
    private val dock = DockController({ switch }, { cable }, panel)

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
        val performed = mutableListOf<PhoneAction>()
        override fun isAvailable() = true
        override fun unavailableMessage() = "no backend"
        override fun capture(): CaptureResult {
            val s = if (screens.size > 1) screens.removeAt(0) else screens.first()
            return CaptureResult.Ok(s)
        }
        override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult {
            performed += action
            return PerformResult.Ok("done")
        }
    }

    private val phone = FakePhone(mutableListOf(notes))
    private val log = InMemorySupervisedStepLog()

    private val auto = object : OwnerApprover {
        override fun approveSession(client: String, timeoutMs: Long) = OwnerAnswer.ALLOWED
        override fun approveStep(client: String, step: PendingStep, timeoutMs: Long) = OwnerAnswer.ALLOWED
    }

    private val bridge = PhoneAgentBridge(
        enabled = { dock.allowed() },
        access = phone,
        approver = auto,
        stepLog = log,
        nowMs = { 1_000_000L },
        settleMs = 0,
        sleep = {},
        stopped = { dock.held },
        mode = BridgeMode(
            approvalLabel = "dock",
            offMessage = { dock.refusal() ?: PhoneAgentBridge.OFF_MESSAGE },
            refuseStep = DockTapRules::refusal,
            onScreenShared = { dock.darken() },
            onHandBack = { dock.light() },
            leaveOwnApp = true,
        ),
    )

    private fun idOf(obs: ScreenObservation, label: String) = obs.elements.first { it.text == label }.id

    private fun tap(obs: ScreenObservation, label: String): BridgeReply {
        bridge.readScreen("pi")
        return bridge.act("pi", mapOf("action" to "tap", "element" to idOf(obs, label).toString(), "reason" to "test"))
    }

    @Test
    fun `refused unless the switch is on and the cable links a computer`() {
        switch = false
        assertTrue(bridge.readScreen("pi").text.contains("Dock mode is off"))
        switch = true
        cable = DockCable(powered = false, computerLink = false)
        assertTrue(bridge.readScreen("pi").text.contains("not plugged in"))
        cable = DockCable(powered = true, computerLink = false)
        assertTrue(bridge.readScreen("pi").text.contains("no USB data link"))
        cable = DockCable(powered = true, computerLink = true, wirelessDebugging = true)
        assertTrue(bridge.readScreen("pi").text.contains("Wireless debugging"))
        assertTrue(phone.performed.isEmpty())
        assertFalse(panel.dark)
    }

    @Test
    fun `an ordinary tap runs without asking and the panel goes dark`() {
        val reply = tap(notes, "New note")
        assertFalse(reply.refused, reply.text)
        assertEquals(1, phone.performed.size)
        assertTrue(panel.dark)
        assertEquals("dock", log.all().last().approval)
    }

    @Test
    fun `a password screen is not shown and lights the panel`() {
        panel.dark = true
        val login = screen(
            "com.example.bank",
            extra = "<node password=\"true\" class=\"android.widget.EditText\" package=\"com.example.bank\" bounds=\"[0,0][10,10]\"/>",
        )
        phone.screens = mutableListOf(login)
        assertTrue(bridge.readScreen("pi").refused)
        assertFalse(panel.dark)
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `buttons that post or agree are the owner's even though the screen is readable`() {
        for (label in listOf("Post", "Share", "I agree", "Sign in", "Reply all", "Accept cookies")) {
            val feed = screen("com.example.social", label, "Search")
            phone.screens = mutableListOf(feed)
            val reply = tap(feed, label)
            assertTrue(reply.refused, "$label: ${reply.text}")
        }
        assertTrue(phone.performed.isEmpty())
        assertFalse(panel.dark)
    }

    @Test
    fun `ordinary words that only resemble those buttons stay tappable`() {
        for (label in listOf("Posts", "Shared with me", "Accessibility tips", "Booking history", "Search")) {
            val list = screen("com.example.app", label)
            assertNull(DockTapRules.refusal(PhoneAction.Tap(idOf(list, label), 255, 140, "test"), list), label)
        }
    }

    @Test
    fun `an unlabelled button and a sideways swipe are the owner's`() {
        val icon = screen(
            "com.example.app",
            extra = "<node resource-id=\"com.example.app:id/fab\" clickable=\"true\" class=\"android.widget.ImageButton\" " +
                "package=\"com.example.app\" bounds=\"[700,1700][800,1800]\"/>",
        )
        val button = icon.elements.first { it.resourceId.endsWith("fab") }
        assertNotNull(DockTapRules.refusal(PhoneAction.Tap(button.id, button.centerX, button.centerY, "test"), icon))
        bridge.readScreen("pi")
        assertTrue(bridge.act("pi", mapOf("action" to "scroll", "direction" to "left", "reason" to "test")).refused)
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun `a risky label under the tapped row is found`() {
        val row = screen(
            "com.example.app",
            extra = "<node clickable=\"true\" package=\"com.example.app\" class=\"android.widget.LinearLayout\" bounds=\"[0,600][1000,800]\">" +
                "<node text=\"Sign out\" package=\"com.example.app\" class=\"android.widget.TextView\" bounds=\"[20,620][300,660]\"/></node>",
        )
        val target = row.elements.first { it.clickable }
        assertNotNull(DockTapRules.refusal(PhoneAction.Tap(target.id, target.centerX, target.centerY, "test"), row))
    }

    @Test
    fun `terminal and root apps and confirm dialogs are the owner's`() {
        val su = screen("com.topjohnwu.magisk", "Deny", "Continue")
        assertNotNull(DockTapRules.refusal(PhoneAction.Tap(idOf(su, "Continue"), 255, 240, "test"), su))
        assertNotNull(DockTapRules.refusal(PhoneAction.OpenApp("com.termux", "test"), notes))
        assertNull(DockTapRules.refusal(PhoneAction.OpenApp("com.example.notes", "test"), notes))
        for (label in listOf("OK", "Yes", "Grant")) {
            val dialog = screen("com.example.app", label)
            assertNotNull(DockTapRules.refusal(PhoneAction.Tap(idOf(dialog, label), 255, 140, "test"), dialog), label)
        }
    }

    @Test
    fun `DroidCommand in front is left with Home first`() {
        phone.screens = mutableListOf(screen("ai.droidcommand.app", "Dock mode"), notes)
        val reply = bridge.readScreen("pi")
        assertFalse(reply.refused, reply.text)
        assertTrue(phone.performed.single() is PhoneAction.Home)
    }

    @Test
    fun `the power button pauses dock mode until the cable is replugged`() {
        dock.refresh()
        assertTrue(panel.awake)
        assertFalse(bridge.readScreen("pi").refused)
        dock.screenWentOff()
        assertTrue(dock.held)
        assertFalse(panel.awake)
        // Nothing is sent to the panel while the phone is asleep; it is lit once the phone wakes.
        dock.refresh()
        assertTrue(panel.dark)
        dock.screenCameOn()
        assertFalse(panel.dark)
        assertTrue(bridge.readScreen("pi").refused)
        assertFalse(panel.dark)

        cable = DockCable(powered = false, computerLink = false)
        dock.refresh()
        cable = DockCable(powered = true, computerLink = true)
        dock.refresh()
        assertFalse(dock.held)
        assertTrue(panel.awake)
    }

    @Test
    fun `a screen timing out without stay-awake does not pause dock mode`() {
        dock.screenWentOff()
        assertFalse(dock.held)
    }

    @Test
    fun `unplugging or switching off lights the screen and releases stay-awake`() {
        dock.refresh()
        dock.darken()
        cable = DockCable(powered = false, computerLink = false)
        dock.refresh()
        assertFalse(panel.dark)
        assertFalse(panel.awake)

        cable = DockCable(powered = true, computerLink = true)
        dock.refresh()
        dock.darken()
        switch = false
        dock.refresh()
        assertFalse(panel.dark)
        assertFalse(panel.awake)
    }

    @Test
    fun `the dock key reaches only the dock protocol`() {
        val agent = PhoneAgentBridge({ false }, phone, auto, nowMs = { 1_000_000L }, settleMs = 0, sleep = {})
        val agentKey = "a".repeat(64)
        val dockKey = "d".repeat(64)
        val server = PhoneMcpHttpServer(
            PhoneMcpProtocol(agent),
            { agentKey },
            port = 0,
            dockProtocol = PhoneMcpProtocol(bridge, dock = dock),
            dockToken = { dockKey },
        )
        server.start()
        try {
            fun call(key: String, body: String) = server.answer(
                PhoneMcpHttpServer.HttpRequest(
                    "POST",
                    "/mcp",
                    mapOf("host" to "127.0.0.1:${server.boundPort}", "authorization" to "Bearer $key"),
                    body,
                ),
            )
            val list = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
            assertTrue(call(dockKey, list).body!!.contains("phone_screen"))
            assertFalse(call(agentKey, list).body!!.contains("phone_screen"))
            assertEquals(401, call("x".repeat(64), list).status)
            val off = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_screen","arguments":{"panel":"off"}}}"""
            assertTrue(call(dockKey, off).body!!.contains("\"isError\":false"))
            assertTrue(panel.dark)
            assertTrue(call(agentKey, off).body!!.contains("Unknown tool"))
        } finally {
            server.stop()
        }
    }
}

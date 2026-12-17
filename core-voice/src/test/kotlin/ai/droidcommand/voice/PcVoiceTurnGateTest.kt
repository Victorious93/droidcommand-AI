package ai.droidcommand.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcVoiceTurnGateTest {
    private val gate = PcVoiceTurnGate<String>()
    private val drafts = mutableListOf<String>()
    private val sent = mutableListOf<Pair<String, String>>()
    private val spoken = mutableListOf<String>()

    private fun begin() = assertNotNull(gate.begin(foreground = true, microphonePermitted = true, verifiedPc = "home-v1"))

    private fun draft(token: PcVoiceTurnGate.Token) = gate.transcript(token, " hello ", drafts::add)

    private fun submit(token: PcVoiceTurnGate.Token, text: String = "approved", target: String? = "home-v1") =
        gate.submit(token, text, target) { pc, message -> sent.add(pc to message) }

    private fun reply(token: PcVoiceTurnGate.Token, source: String = "home-v1", target: String? = "home-v1") =
        gate.reply(token, source, target, "reply", spoken::add)

    @Test
    fun `start requires foreground permission and a verified home PC`() {
        assertNull(gate.begin(false, true, "home-v1"))
        assertNull(gate.begin(true, false, "home-v1"))
        assertNull(gate.begin(true, true, null))
        begin()
        assertNull(gate.begin(true, true, "home-v2"))
        assertEquals(PcVoiceTurnGate.Stage.LISTENING, gate.stage())
    }

    @Test
    fun `dictation only drafts and one explicit send admits one reply`() {
        val token = begin()
        assertFalse(submit(token))
        assertFalse(reply(token))
        assertTrue(draft(token))
        assertFalse(draft(token))
        assertEquals(listOf("hello"), drafts)
        assertTrue(sent.isEmpty())
        assertTrue(spoken.isEmpty())
        assertTrue(submit(token, "  approved edit  "))
        assertFalse(submit(token))
        assertTrue(reply(token))
        assertFalse(reply(token))
        assertEquals(listOf("home-v1" to "approved edit"), sent)
        assertEquals(listOf("reply"), spoken)
        assertEquals(PcVoiceTurnGate.Stage.REPLIED, gate.stage())
    }

    @Test
    fun `blank and cloud slash command do not reach the PC sender`() {
        val token = begin()
        assertTrue(draft(token))
        assertFalse(submit(token, "   "))
        assertFalse(submit(token, " /claude override "))
        assertTrue(sent.isEmpty())
        assertEquals(PcVoiceTurnGate.Stage.REVIEW, gate.stage())
    }

    @Test
    fun `a replaced or unverified destination drops the draft and never sends it`() {
        val first = begin()
        assertTrue(draft(first))
        assertFalse(submit(first, target = "other-pc"))
        assertFalse(submit(first))
        val second = begin()
        assertTrue(draft(second))
        assertFalse(submit(second, target = null))
        assertTrue(sent.isEmpty())
        assertEquals(PcVoiceTurnGate.Stage.IDLE, gate.stage())
    }

    @Test
    fun `a reply from another destination or after a settings change cannot play`() {
        val first = begin()
        assertTrue(draft(first))
        assertTrue(submit(first))
        assertFalse(reply(first, source = "other-pc"))
        assertFalse(reply(first))
        val second = begin()
        assertTrue(draft(second))
        assertTrue(submit(second))
        assertFalse(reply(second, target = null))
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun `end drops synchronous cancellation callbacks and late work from the old turn`() {
        val first = begin()
        assertTrue(draft(first))
        assertTrue(submit(first))
        gate.end { ended ->
            assertEquals(first, ended)
            assertFalse(reply(ended))
            assertFalse(draft(ended))
        }
        val second = begin()
        assertFalse(reply(first))
        assertFalse(draft(first))
        assertFalse(submit(first))
        assertTrue(draft(second))
        assertTrue(submit(second))
        assertTrue(reply(second))
        assertEquals(listOf("reply"), spoken)
    }
}

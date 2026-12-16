package ai.droidcommand.app.ui.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedTextReceiveLeaseTest {
    private var now = 100L
    private val main = SharedTextReceiveLease.Main { now }

    private fun preview() = SharedTextReceiveLease.Preview { now }

    @Test
    fun `unarmed or background main cannot open a receive window`() {
        val request = assertNotNull(preview().request())
        assertNull(main.challenge(request))
        assertNull(main.arm(foreground = false))
        assertNull(main.challenge(request))
    }

    @Test
    fun `stage does not grant background access and exact foreground confirmation consumes once`() {
        val preview = preview()
        assertNotNull(main.arm(foreground = true))
        val grant = assertNotNull(main.challenge(assertNotNull(preview.request())))
        assertNull(main.challenge(assertNotNull(preview().request())))
        val offer = assertNotNull(preview.offer(grant, "  owner text  "))
        assertNull(preview.offer(grant, "duplicate"))
        assertTrue(main.stage(offer))
        assertFalse(main.stage(offer))
        assertNull(main.pending(foreground = false))
        val shown = assertNotNull(main.pending(foreground = true))
        assertNull(main.consume(shown, foreground = false))
        assertNull(main.consume(SharedTextReceiveLease.Receipt(shown.text), foreground = true))
        assertEquals("  owner text  ", main.consume(shown, foreground = true))
        assertNull(main.consume(shown, foreground = true))
    }

    @Test
    fun `rearming refuses previous challenge even with same preview nonce`() {
        val preview = preview()
        val request = assertNotNull(preview.request())
        assertNotNull(main.arm(foreground = true))
        val oldGrant = assertNotNull(main.challenge(request))
        assertNotNull(main.arm(foreground = true))
        assertNotNull(main.challenge(request))
        assertFalse(main.stage(assertNotNull(preview.offer(oldGrant, "old"))))
    }

    @Test
    fun `expired or malformed offers fail without returning private text`() {
        val preview = preview()
        assertNotNull(main.arm(foreground = true))
        val grant = assertNotNull(main.challenge(assertNotNull(preview.request())))
        assertNull(preview.offer(grant, " "))
        val oversized = "x".repeat(SharedTextReceiveLease.MAX_TEXT_CHARS + 1)
        assertNull(preview.offer(grant, oversized))
        assertFalse(main.stage(SharedTextReceiveLease.Offer(grant, oversized)))
        assertNull(preview.offer(SharedTextReceiveLease.Grant(grant.previewNonce, grant.challenge, grant.expiresAt + 1), "text"))
        val offer = assertNotNull(preview.offer(grant, "text"))
        now = grant.expiresAt
        assertFalse(main.stage(offer))
        assertNull(main.pending(foreground = true))
    }

    @Test
    fun `late challenge and late confirmation are refused`() {
        assertNotNull(main.arm(foreground = true))
        now += SharedTextReceiveLease.RECEIVE_MILLIS
        assertNull(main.challenge(assertNotNull(preview().request())))
        assertNotNull(main.arm(foreground = true))
        val preview = preview()
        val grant = assertNotNull(main.challenge(assertNotNull(preview.request())))
        assertTrue(main.stage(assertNotNull(preview.offer(grant, "text"))))
        val shown = assertNotNull(main.pending(foreground = true))
        now = grant.expiresAt
        assertNull(main.consume(shown, foreground = true))
    }

    @Test
    fun `stopped preview and cleared receiver cannot hand off preexisting payloads`() {
        val preview = preview()
        assertNotNull(main.arm(foreground = true))
        val grant = assertNotNull(main.challenge(assertNotNull(preview.request())))
        preview.close()
        assertNull(preview.request())
        assertNull(preview.offer(grant, "text"))
        main.clear()
        assertFalse(main.stage(SharedTextReceiveLease.Offer(grant, "text")))
    }
}

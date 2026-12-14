package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockedButtonsTest {
    @Test
    fun `never-tap labels are blocked in any casing`() {
        val labels = listOf(
            "Approve", "ALLOW ONCE", "Send", "Pay", "Buy", "Delete", "Uninstall", "Install",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
            assertNotNull(BlockedButtons.blockedLabel("  $label  "))
        }
    }

    @Test
    fun `pay now and buy now are blocked`() {
        assertEquals("pay now", BlockedButtons.blockedLabel("Pay now"))
        assertEquals("buy now", BlockedButtons.blockedLabel("BUY NOW"))
        assertEquals("install anyway", BlockedButtons.blockedLabel("Install anyway"))
    }

    @Test
    fun `ordinary labels are not blocked`() {
        assertFalse(BlockedButtons.isBlocked("Search"))
        assertFalse(BlockedButtons.isBlocked("Next"))
        assertFalse(BlockedButtons.isBlocked("Open"))
        assertNull(BlockedButtons.blockedLabel(""))
        assertNull(BlockedButtons.blockedLabel("   "))
    }
}

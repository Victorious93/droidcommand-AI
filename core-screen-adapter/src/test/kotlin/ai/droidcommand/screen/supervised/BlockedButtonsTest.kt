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

    @Test
    fun `order, subscription and money-transfer labels are blocked`() {
        val labels = listOf(
            "Place order", "Place your order", "Order now", "Confirm order", "Submit order",
            "Complete order", "Subscribe", "Start free trial", "Donate", "Donate now",
            "Send money", "Transfer money", "Subscribe now",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
    }

    @Test
    fun `look-alike labels that do not send or buy stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Unsubscribe"))
        assertFalse(BlockedButtons.isBlocked("Orders"))
        assertFalse(BlockedButtons.isBlocked("Order history"))
        assertFalse(BlockedButtons.isBlocked("Donations"))
        assertFalse(BlockedButtons.isBlocked("Subscriptions"))
    }
}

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

    @Test
    fun `checkout, bid, payment and top-up labels are blocked`() {
        val labels = listOf(
            "Checkout", "Proceed to checkout", "Place bid", "Bid now", "Make payment",
            "Send payment", "Authorize payment", "Add funds", "Top up", "Top up now",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
    }

    @Test
    fun `look-alike labels for checkout, bids and top-ups stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Checkouts"))
        assertFalse(BlockedButtons.isBlocked("Bidding rules"))
        assertFalse(BlockedButtons.isBlocked("Payment history"))
        assertFalse(BlockedButtons.isBlocked("Top upcoming"))
        assertFalse(BlockedButtons.isBlocked("Funds overview"))
    }

    @Test
    fun `withdrawal, transfer and renewal labels are blocked`() {
        val labels = listOf(
            "Withdraw", "WITHDRAW", "Withdraw now", "Cash out", "Cash out now", "Transfer funds",
            "Confirm transfer", "Renew subscription", "Renew subscription now",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("withdraw", BlockedButtons.blockedLabel("Withdraw now"))
        assertEquals("confirm transfer", BlockedButtons.blockedLabel("  Confirm   Transfer "))
    }

    @Test
    fun `look-alike labels for withdrawals, transfers and renewals stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Withdrawals"))
        assertFalse(BlockedButtons.isBlocked("Withdrawal history"))
        assertFalse(BlockedButtons.isBlocked("Cash outlook"))
        assertFalse(BlockedButtons.isBlocked("Transfer history"))
        assertFalse(BlockedButtons.isBlocked("Transferred files"))
        assertFalse(BlockedButtons.isBlocked("Renewal date"))
        assertFalse(BlockedButtons.isBlocked("Subscription renewal info"))
    }

    @Test
    fun `form and post submission labels are blocked`() {
        val labels = listOf(
            "Submit", "SUBMIT", "Submit form", "Submit feedback", "Publish", "Publish now", "Tweet", "  Tweet   now ",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("submit", BlockedButtons.blockedLabel("Submit feedback"))
        assertEquals("publish", BlockedButtons.blockedLabel("Publish now"))
        assertEquals("tweet", BlockedButtons.blockedLabel("  Tweet   now "))
    }

    @Test
    fun `look-alike labels for submissions stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Submitted"))
        assertFalse(BlockedButtons.isBlocked("Submissions"))
        assertFalse(BlockedButtons.isBlocked("Published posts"))
        assertFalse(BlockedButtons.isBlocked("Publishing options"))
        assertFalse(BlockedButtons.isBlocked("Publisher"))
        assertFalse(BlockedButtons.isBlocked("Tweets"))
        assertFalse(BlockedButtons.isBlocked("Retweeted by"))
    }

    @Test
    fun `booking, reservation and premium upgrade labels are blocked`() {
        val labels = listOf(
            "Book now", "BOOK NOW", "Confirm booking", "Reserve now", "Confirm reservation",
            "Go premium", "Go premium today", "Get premium", "Upgrade now", "Upgrade to premium",
            "  Upgrade   to   Premium ",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("book now", BlockedButtons.blockedLabel("Book now"))
        assertEquals("upgrade to premium", BlockedButtons.blockedLabel("  Upgrade   to   Premium "))
    }

    @Test
    fun `look-alike labels for bookings and upgrades stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Book"))
        assertFalse(BlockedButtons.isBlocked("Book club"))
        assertFalse(BlockedButtons.isBlocked("Bookmarks"))
        assertFalse(BlockedButtons.isBlocked("Booking history"))
        assertFalse(BlockedButtons.isBlocked("Reservations"))
        assertFalse(BlockedButtons.isBlocked("Reserved seats"))
        assertFalse(BlockedButtons.isBlocked("Premium features"))
        assertFalse(BlockedButtons.isBlocked("Upgrade available"))
        assertFalse(BlockedButtons.isBlocked("Upgrades"))
    }

    @Test
    fun `erase and reset labels are blocked`() {
        val labels = listOf(
            "Factory reset", "FACTORY RESET", "Erase all data", "Erase everything", "Wipe data",
            "Wipe device", "Reset phone", "  Factory   Reset ", "Confirm factory reset",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("factory reset", BlockedButtons.blockedLabel("  Factory   Reset "))
        assertEquals("wipe data", BlockedButtons.blockedLabel("Wipe data"))
    }

    @Test
    fun `look-alike labels for erase and reset stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Reset"))
        assertFalse(BlockedButtons.isBlocked("Reset password"))
        assertFalse(BlockedButtons.isBlocked("Reset zoom"))
        assertFalse(BlockedButtons.isBlocked("Erase"))
        assertFalse(BlockedButtons.isBlocked("Wipe"))
        assertFalse(BlockedButtons.isBlocked("Wipe screen"))
        assertFalse(BlockedButtons.isBlocked("Factory settings"))
        assertFalse(BlockedButtons.isBlocked("Data usage"))
    }

    @Test
    fun `clear data and empty trash labels are blocked`() {
        val labels = listOf(
            "Clear all data", "CLEAR DATA", "Clear storage", "Empty trash", "Empty recycle bin",
            "Format SD card", "  Clear   data ", "Confirm clear data",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("clear data", BlockedButtons.blockedLabel("  Clear   data "))
        assertEquals("empty trash", BlockedButtons.blockedLabel("Empty trash"))
    }

    @Test
    fun `look-alike labels for clearing and trash stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Clear"))
        assertFalse(BlockedButtons.isBlocked("Clear search"))
        assertFalse(BlockedButtons.isBlocked("Clear cache"))
        assertFalse(BlockedButtons.isBlocked("Clear filters"))
        assertFalse(BlockedButtons.isBlocked("Empty"))
        assertFalse(BlockedButtons.isBlocked("Trash"))
        assertFalse(BlockedButtons.isBlocked("Empty state"))
        assertFalse(BlockedButtons.isBlocked("Format"))
        assertFalse(BlockedButtons.isBlocked("Data saver"))
    }

    @Test
    fun `close account and cancel subscription labels are blocked`() {
        val labels = listOf(
            "Close account", "CLOSE MY ACCOUNT", "Deactivate account", "Cancel subscription",
            "Cancel order", "Cancel booking", "  Cancel   order ", "Confirm cancel subscription",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("cancel order", BlockedButtons.blockedLabel("  Cancel   order "))
        assertEquals("close my account", BlockedButtons.blockedLabel("Close my account"))
    }

    @Test
    fun `look-alike labels for closing and cancelling stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Cancel"))
        assertFalse(BlockedButtons.isBlocked("Close"))
        assertFalse(BlockedButtons.isBlocked("Account"))
        assertFalse(BlockedButtons.isBlocked("Account settings"))
        assertFalse(BlockedButtons.isBlocked("Switch account"))
        assertFalse(BlockedButtons.isBlocked("Subscription details"))
        assertFalse(BlockedButtons.isBlocked("Order history"))
        assertFalse(BlockedButtons.isBlocked("Cancel download"))
        assertFalse(BlockedButtons.isBlocked("Booking history"))
    }

    @Test
    fun `grant access and device admin labels are blocked`() {
        val labels = listOf(
            "Grant access", "GRANT PERMISSION", "Grant all permissions", "Activate this device admin app",
            "Activate device admin app", "Enable device admin", "  Grant   access ", "Confirm grant access",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("grant access", BlockedButtons.blockedLabel("  Grant   access "))
        assertEquals("enable device admin", BlockedButtons.blockedLabel("Enable device admin"))
    }

    @Test
    fun `look-alike labels for granting and device admin stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Grant"))
        assertFalse(BlockedButtons.isBlocked("Permissions"))
        assertFalse(BlockedButtons.isBlocked("Access"))
        assertFalse(BlockedButtons.isBlocked("Activate"))
        assertFalse(BlockedButtons.isBlocked("Device admin apps"))
        assertFalse(BlockedButtons.isBlocked("Access history"))
        assertFalse(BlockedButtons.isBlocked("Permission manager"))
    }

    @Test
    fun `payment method and bank link labels are blocked`() {
        val labels = listOf(
            "Add payment method", "ADD CREDIT CARD", "Add debit card", "Add bank account",
            "Link bank account", "Save card", "  Add   payment  method ", "Confirm save card",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("add payment method", BlockedButtons.blockedLabel("  Add   payment  method "))
        assertEquals("link bank account", BlockedButtons.blockedLabel("Link bank account"))
    }

    @Test
    fun `look-alike labels for payment methods and bank links stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Add"))
        assertFalse(BlockedButtons.isBlocked("Add to cart"))
        assertFalse(BlockedButtons.isBlocked("Add friend"))
        assertFalse(BlockedButtons.isBlocked("Payment methods"))
        assertFalse(BlockedButtons.isBlocked("Credit card offers"))
        assertFalse(BlockedButtons.isBlocked("Bank holidays"))
        assertFalse(BlockedButtons.isBlocked("Card details"))
        assertFalse(BlockedButtons.isBlocked("Save"))
        assertFalse(BlockedButtons.isBlocked("Saved cards"))
    }

    @Test
    fun `emergency call and alert labels are blocked`() {
        val labels = listOf(
            "Emergency call", "EMERGENCY SOS", "Call emergency services", "Call 911", "Call 112", "Call 999",
            "  Call   911 ", "Make emergency call", "Hold to call 911",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("call 911", BlockedButtons.blockedLabel("  Call   911 "))
        assertEquals("emergency call", BlockedButtons.blockedLabel("Emergency call"))
    }

    @Test
    fun `look-alike labels for emergency calls stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Call"))
        assertFalse(BlockedButtons.isBlocked("Call history"))
        assertFalse(BlockedButtons.isBlocked("Call back"))
        assertFalse(BlockedButtons.isBlocked("Emergency contacts"))
        assertFalse(BlockedButtons.isBlocked("Emergency information"))
        assertFalse(BlockedButtons.isBlocked("Emergency alerts"))
        assertFalse(BlockedButtons.isBlocked("Call 9111"))
        assertFalse(BlockedButtons.isBlocked("Call 1120"))
    }

    @Test
    fun `sideload and phone protection labels are blocked`() {
        val labels = listOf(
            "Allow from this source", "ALLOW FROM THIS SOURCE", "Unlock bootloader", "Disable Play Protect",
            "Turn off Play Protect", "  Turn   off  Play Protect ", "Yes, unlock bootloader",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("unlock bootloader", BlockedButtons.blockedLabel("Unlock bootloader"))
        assertEquals("turn off play protect", BlockedButtons.blockedLabel("  Turn   off  Play Protect "))
    }

    @Test
    fun `look-alike labels for sideloading and phone protection stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Play Protect"))
        assertFalse(BlockedButtons.isBlocked("Play Protect certification"))
        assertFalse(BlockedButtons.isBlocked("Scan apps with Play Protect"))
        assertFalse(BlockedButtons.isBlocked("Bootloader version"))
        assertFalse(BlockedButtons.isBlocked("Unlock phone"))
        assertFalse(BlockedButtons.isBlocked("Allow from this sourcebook"))
        assertFalse(BlockedButtons.isBlocked("Turn off screen"))
    }

    @Test
    fun `usb debugging approval labels are blocked`() {
        val labels = listOf(
            "Allow USB debugging", "ALLOW USB DEBUGGING", "Always allow from this computer",
            "Enable USB debugging", "Turn on USB debugging", "  Turn   on  USB   debugging ",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("allow usb debugging", BlockedButtons.blockedLabel("Allow USB debugging"))
        assertEquals("turn on usb debugging", BlockedButtons.blockedLabel("  Turn   on  USB   debugging "))
    }

    @Test
    fun `look-alike labels for usb debugging stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("USB debugging"))
        assertFalse(BlockedButtons.isBlocked("Wireless debugging"))
        assertFalse(BlockedButtons.isBlocked("Developer options"))
        assertFalse(BlockedButtons.isBlocked("Revoke USB debugging authorizations"))
        assertFalse(BlockedButtons.isBlocked("Allow from this computer"))
        assertFalse(BlockedButtons.isBlocked("Turn on Wi-Fi"))
    }

    @Test
    fun `reset settings and remove account labels are blocked`() {
        val labels = listOf(
            "Reset all settings", "RESET NETWORK SETTINGS", "Reset app preferences",
            "Reset device", "Remove account", "  Remove   Account ",
        )
        for (label in labels) {
            assertTrue(BlockedButtons.isBlocked(label), label)
        }
        assertEquals("reset all settings", BlockedButtons.blockedLabel("Reset all settings"))
        assertEquals("remove account", BlockedButtons.blockedLabel("  Remove   Account "))
    }

    @Test
    fun `look-alike labels for resets and accounts stay allowed`() {
        assertFalse(BlockedButtons.isBlocked("Reset"))
        assertFalse(BlockedButtons.isBlocked("Reset zoom"))
        assertFalse(BlockedButtons.isBlocked("Reset password"))
        assertFalse(BlockedButtons.isBlocked("Network settings"))
        assertFalse(BlockedButtons.isBlocked("App preferences"))
        assertFalse(BlockedButtons.isBlocked("Devices"))
        assertFalse(BlockedButtons.isBlocked("Account"))
        assertFalse(BlockedButtons.isBlocked("Add account"))
        assertFalse(BlockedButtons.isBlocked("Accounts"))
    }
}

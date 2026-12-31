package ai.droidcommand.screen.supervised

/**
 * Button labels that must never be tapped in any app. A match hands control
 * back instead of showing an approval card for that tap.
 */
object BlockedButtons {
    val LABELS: Set<String> = setOf(
        "approve",
        "allow once",
        "allow always",
        "allow all the time",
        "send",
        "pay",
        "pay now",
        "buy",
        "buy now",
        "purchase",
        "delete",
        "uninstall",
        "install",
        "install anyway",
        "confirm payment",
        // Orders, subscriptions and money transfers (Pilot P0 item 3: ambiguous sends or purchases).
        "place order",
        "place your order",
        "order now",
        "confirm order",
        "submit order",
        "complete order",
        "subscribe",
        "start free trial",
        "donate",
        "donate now",
        "send money",
        "transfer money",
        // Checkout, bids, payments and top-ups (Pilot P0 item 3: ambiguous sends or purchases).
        "checkout",
        "place bid",
        "bid now",
        "make payment",
        "send payment",
        "authorize payment",
        "add funds",
        "top up",
        // Withdrawals, transfers and renewals (Pilot P0 item 3: ambiguous sends or purchases).
        "withdraw",
        "cash out",
        "transfer funds",
        "confirm transfer",
        "renew subscription",
        // Form and post submissions (Pilot P0 item 3: ambiguous sends).
        "submit",
        "publish",
        "tweet",
        // Bookings, reservations and premium upgrades (Pilot P0 item 3: ambiguous purchases).
        "book now",
        "confirm booking",
        "reserve now",
        "confirm reservation",
        "go premium",
        "get premium",
        "upgrade now",
        "upgrade to premium",
        // Irreversible erase and reset actions (Pilot P0 item 3: ambiguous destructive taps).
        "factory reset",
        "erase all data",
        "erase everything",
        "wipe data",
        "wipe device",
        "reset phone",
        // Clearing stored data and emptying the trash (Pilot P0 item 3: ambiguous destructive taps).
        "clear all data",
        "clear data",
        "clear storage",
        "empty trash",
        "empty recycle bin",
        "format sd card",
        // Closing accounts and cancelling subscriptions or orders (Pilot P0 item 3: ambiguous destructive taps).
        "close account",
        "close my account",
        "deactivate account",
        "cancel subscription",
        "cancel order",
        "cancel booking",
        // Granting access and device-admin rights (Pilot P0 item 3: ambiguous permission taps).
        "grant access",
        "grant permission",
        "grant all permissions",
        "activate this device admin app",
        "activate device admin app",
        "enable device admin",
        // Adding a way to pay or a bank link (Pilot P0 item 3: ambiguous payment taps).
        "add payment method",
        "add credit card",
        "add debit card",
        "add bank account",
        "link bank account",
        "save card",
        // Emergency calls and alerts (Pilot P0 item 3: ambiguous sends, a real call to emergency services).
        "emergency call",
        "emergency sos",
        "call emergency services",
        "call 911",
        "call 112",
        "call 999",
        // Sideloading and switching off phone protection (Pilot P0 item 3: ambiguous permission taps).
        "allow from this source",
        "unlock bootloader",
        "disable play protect",
        "turn off play protect",
        // USB debugging approval (Pilot P0 item 3: ambiguous permission taps, opens the phone to a computer).
        "allow usb debugging",
        "always allow from this computer",
        "enable usb debugging",
        "turn on usb debugging",
        // Resetting settings and removing accounts (Pilot P0 item 3: ambiguous destructive taps).
        "reset all settings",
        "reset network settings",
        "reset app preferences",
        "reset device",
        "remove account",
    )

    fun blockedLabel(raw: String): String? {
        val text = normalize(raw)
        if (text.isEmpty()) return null
        if (text in LABELS) return text
        for (label in LABELS) {
            if (text == label || text.startsWith("$label ") || text.endsWith(" $label")) return label
        }
        return null
    }

    fun isBlocked(raw: String): Boolean = blockedLabel(raw) != null

    fun normalize(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")
}

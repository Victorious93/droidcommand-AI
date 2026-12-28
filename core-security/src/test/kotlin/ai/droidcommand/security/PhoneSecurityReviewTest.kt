package ai.droidcommand.security

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneSecurityReviewTest {
    private val today = LocalDate.of(2026, 12, 28)
    private val good = PhoneSecurityFacts(
        screenLockSet = true,
        encryption = StorageEncryption.ACTIVE_PER_USER,
        securityPatch = "2026-12-05",
        developerOptionsOn = false,
        usbDebuggingOn = false,
        vpnUp = true,
    )

    private fun byId(facts: PhoneSecurityFacts) = PhoneSecurityReview.review(facts, today).associateBy { it.id }

    @Test
    fun `a locked, encrypted, patched phone is all good and lists six checks in order`() {
        val findings = PhoneSecurityReview.review(good, today)
        assertEquals(listOf("screen_lock", "encryption", "security_patch", "developer_options", "usb_debugging", "vpn"), findings.map { it.id })
        assertTrue(findings.all { it.result == CheckResult.GOOD }, findings.toString())
    }

    @Test
    fun `no screen lock is a risk and downgrades encryption`() {
        val f = byId(good.copy(screenLockSet = false))
        assertEquals(CheckResult.RISK, f.getValue("screen_lock").result)
        assertEquals(CheckResult.ATTENTION, f.getValue("encryption").result)
    }

    @Test
    fun `encryption states map to results`() {
        assertEquals(CheckResult.ATTENTION, byId(good.copy(encryption = StorageEncryption.ACTIVE_DEFAULT_KEY)).getValue("encryption").result)
        assertEquals(CheckResult.RISK, byId(good.copy(encryption = StorageEncryption.INACTIVE)).getValue("encryption").result)
        assertEquals(CheckResult.RISK, byId(good.copy(encryption = StorageEncryption.UNSUPPORTED)).getValue("encryption").result)
        assertEquals(CheckResult.UNKNOWN, byId(good.copy(encryption = StorageEncryption.UNKNOWN)).getValue("encryption").result)
    }

    @Test
    fun `patch age uses the 90 and 180 day limits and never guesses a bad date`() {
        fun r(p: String?) = byId(good.copy(securityPatch = p)).getValue("security_patch")
        assertEquals(CheckResult.GOOD, r("2026-09-29").result) // 90 days
        assertEquals(CheckResult.ATTENTION, r("2026-09-28").result) // 91 days
        assertEquals(CheckResult.ATTENTION, r("2026-07-01").result) // 180 days
        assertEquals(CheckResult.RISK, r("2026-06-30").result) // 181 days
        assertTrue(r("2026-06-30").detail.contains("system update"))
        assertEquals(CheckResult.UNKNOWN, r(null).result)
        assertEquals(CheckResult.UNKNOWN, r("").result)
        assertEquals(CheckResult.UNKNOWN, r("December 2026").result)
        assertTrue(r("2027-01-05").detail.contains("after today"))
    }

    @Test
    fun `usb debugging is off whenever developer options are off`() {
        assertEquals(CheckResult.GOOD, byId(good.copy(developerOptionsOn = false, usbDebuggingOn = null)).getValue("usb_debugging").result)
        val on = byId(good.copy(developerOptionsOn = true, usbDebuggingOn = true))
        assertEquals(CheckResult.INFO, on.getValue("developer_options").result)
        assertEquals(CheckResult.ATTENTION, on.getValue("usb_debugging").result)
        assertEquals(CheckResult.UNKNOWN, byId(good.copy(developerOptionsOn = null, usbDebuggingOn = null)).getValue("usb_debugging").result)
    }

    @Test
    fun `no vpn is information, not a risk, and a failed read says so`() {
        assertEquals(CheckResult.INFO, byId(good.copy(vpnUp = false)).getValue("vpn").result)
        val unknown = byId(good.copy(vpnUp = null, screenLockSet = null))
        assertEquals(CheckResult.UNKNOWN, unknown.getValue("vpn").result)
        assertEquals(CheckResult.UNKNOWN, unknown.getValue("screen_lock").result)
        assertTrue(unknown.getValue("vpn").detail.startsWith("Couldn't check"))
    }
}

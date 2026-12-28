package ai.droidcommand.security

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * What the app read about this phone's own security, for the read-only Phone security page (phase 1).
 *
 * Every field is read through a standard Android call that needs no new permission. `null` means the read failed or
 * the phone did not answer; the review then says "Couldn't check" and never guesses a value.
 */
data class PhoneSecurityFacts(
    /** `KeyguardManager.isDeviceSecure`: a PIN, pattern or password (or a biometric backed by one) is set. */
    val screenLockSet: Boolean?,
    /** `DevicePolicyManager.getStorageEncryptionStatus`, mapped by the app. */
    val encryption: StorageEncryption,
    /** `Build.VERSION.SECURITY_PATCH`, as the phone reports it (normally `YYYY-MM-DD`). */
    val securityPatch: String?,
    /** `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED`. */
    val developerOptionsOn: Boolean?,
    /** `Settings.Global.ADB_ENABLED` (USB debugging). */
    val usbDebuggingOn: Boolean?,
    /** The active network has the VPN transport. Says nothing about which VPN it is. */
    val vpnUp: Boolean?,
)

enum class StorageEncryption { ACTIVE_PER_USER, ACTIVE, ACTIVE_DEFAULT_KEY, INACTIVE, UNSUPPORTED, UNKNOWN }

enum class CheckResult { GOOD, ATTENTION, RISK, INFO, UNKNOWN }

data class PhoneSecurityFinding(val id: String, val title: String, val result: CheckResult, val detail: String)

/**
 * Turns [PhoneSecurityFacts] into findings in plain words. Pure and device-free so it is tested on the JVM.
 *
 * The patch-age limits (90 and 180 days) are this app's own rule of thumb, not an Android or vendor rule.
 */
object PhoneSecurityReview {
    const val PATCH_ATTENTION_DAYS = 90L
    const val PATCH_RISK_DAYS = 180L

    fun review(facts: PhoneSecurityFacts, today: LocalDate): List<PhoneSecurityFinding> = listOf(
        screenLock(facts.screenLockSet),
        encryption(facts.encryption, facts.screenLockSet),
        patch(facts.securityPatch, today),
        developerOptions(facts.developerOptionsOn),
        usbDebugging(facts.usbDebuggingOn, facts.developerOptionsOn),
        vpn(facts.vpnUp),
    )

    private fun screenLock(set: Boolean?) = when (set) {
        true -> PhoneSecurityFinding("screen_lock", "Screen lock", CheckResult.GOOD, "A PIN, pattern or password is set.")
        false -> PhoneSecurityFinding(
            "screen_lock",
            "Screen lock",
            CheckResult.RISK,
            "No PIN, pattern or password is set, so anyone holding the phone can open it.",
        )
        null -> unknown("screen_lock", "Screen lock")
    }

    private fun encryption(e: StorageEncryption, lockSet: Boolean?) = when (e) {
        StorageEncryption.ACTIVE_PER_USER, StorageEncryption.ACTIVE -> PhoneSecurityFinding(
            "encryption",
            "Storage encryption",
            if (lockSet == false) CheckResult.ATTENTION else CheckResult.GOOD,
            if (lockSet == false) {
                "Storage is encrypted, but with no screen lock the key is not protected by anything you know."
            } else {
                "Storage is encrypted."
            },
        )
        StorageEncryption.ACTIVE_DEFAULT_KEY -> PhoneSecurityFinding(
            "encryption",
            "Storage encryption",
            CheckResult.ATTENTION,
            "Storage is encrypted with a default key, not one tied to your screen lock. Setting a screen lock fixes this.",
        )
        StorageEncryption.INACTIVE -> PhoneSecurityFinding(
            "encryption",
            "Storage encryption",
            CheckResult.RISK,
            "Storage is not encrypted.",
        )
        StorageEncryption.UNSUPPORTED -> PhoneSecurityFinding(
            "encryption",
            "Storage encryption",
            CheckResult.RISK,
            "This phone reports that it can't encrypt storage.",
        )
        StorageEncryption.UNKNOWN -> unknown("encryption", "Storage encryption")
    }

    private fun patch(raw: String?, today: LocalDate): PhoneSecurityFinding {
        val date = raw?.trim()?.takeIf { it.isNotEmpty() }?.let {
            try {
                LocalDate.parse(it)
            } catch (_: DateTimeParseException) {
                null
            }
        } ?: return unknown("security_patch", "Security patch")
        val days = ChronoUnit.DAYS.between(date, today)
        val result = when {
            days > PATCH_RISK_DAYS -> CheckResult.RISK
            days > PATCH_ATTENTION_DAYS -> CheckResult.ATTENTION
            else -> CheckResult.GOOD
        }
        val age = when {
            days < 0 -> "dated after today's date on this phone"
            days < 31 -> "less than a month old"
            else -> "about ${days / 30} months old"
        }
        val advice = if (result == CheckResult.GOOD) "" else " Check for a system update."
        return PhoneSecurityFinding("security_patch", "Security patch", result, "$date, $age.$advice")
    }

    private fun developerOptions(on: Boolean?) = when (on) {
        false -> PhoneSecurityFinding("developer_options", "Developer options", CheckResult.GOOD, "Off.")
        true -> PhoneSecurityFinding(
            "developer_options",
            "Developer options",
            CheckResult.INFO,
            "On. That's expected if you use Shizuku or ADB tools.",
        )
        null -> unknown("developer_options", "Developer options")
    }

    private fun usbDebugging(on: Boolean?, devOptions: Boolean?) = when {
        on == false || devOptions == false -> PhoneSecurityFinding("usb_debugging", "USB debugging", CheckResult.GOOD, "Off.")
        on == true -> PhoneSecurityFinding(
            "usb_debugging",
            "USB debugging",
            CheckResult.ATTENTION,
            "On. A computer you allowed before can run commands on this phone over USB. Turn it off when you're not using it.",
        )
        else -> unknown("usb_debugging", "USB debugging")
    }

    private fun vpn(up: Boolean?) = when (up) {
        true -> PhoneSecurityFinding("vpn", "VPN", CheckResult.GOOD, "A VPN is up. This check can't tell which VPN it is.")
        false -> PhoneSecurityFinding("vpn", "VPN", CheckResult.INFO, "No VPN is up right now.")
        null -> unknown("vpn", "VPN")
    }

    private fun unknown(id: String, title: String) =
        PhoneSecurityFinding(id, title, CheckResult.UNKNOWN, "Couldn't check this on this phone.")
}

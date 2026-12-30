package ai.droidcommand.security

/**
 * What the Phone security page knows about one installed app. Null means Android did not say (for example a
 * setting this phone hides). [installer] is the package that installed it, or null when Android records none
 * (installed with adb or a file manager that does not report itself).
 */
data class AppFacts(
    val packageName: String,
    val label: String,
    val system: Boolean,
    val installer: String?,
    val canInstallApps: Boolean?,
    val accessibility: Boolean,
    val deviceAdmin: Boolean,
    val notificationAccess: Boolean?,
    val drawOverApps: Boolean?,
    val newSinceLastCheck: Boolean,
)

/**
 * Turns [AppFacts] into one finding per kind of risk, each naming the apps it found. Pure and device-free so it is
 * tested on the JVM. None of these mean an app is malware: they are the powers spyware and fake apps usually need,
 * so the owner can check each one is an app they meant to give it to. Preinstalled system apps are left out of
 * every list except new installs, since the owner cannot remove most of them.
 */
object RiskyAppsReview {
    const val PLAY_STORE = "com.android.vending"
    const val MAX_NAMES = 8

    fun review(apps: List<AppFacts>, selfPackage: String, notificationListReadable: Boolean): List<PhoneSecurityFinding> {
        val user = apps.filter { !it.system && it.packageName != selfPackage }
        return listOf(
            list("apps_new", "New or updated since your last check", apps.filter { it.newSinceLastCheck && it.packageName != selfPackage }, CheckResult.INFO, "No apps were installed or updated since your last check.", "Installed or updated since your last check: "),
            list("apps_outside_play", "Installed outside the Play Store", user.filter { it.installer != PLAY_STORE }, CheckResult.INFO, "Every app you installed came from the Play Store.", "Make sure you meant to install these: "),
            list("apps_install_others", "Allowed to install other apps", user.filter { it.canInstallApps == true }, CheckResult.ATTENTION, "No app you installed can install other apps.", "These can install apps without the Play Store: "),
            list("apps_accessibility", "Accessibility access", user.filter { it.accessibility }, CheckResult.ATTENTION, "No app you installed has accessibility access.", "These can read the screen and tap for you: "),
            list("apps_device_admin", "Device admin", user.filter { it.deviceAdmin }, CheckResult.ATTENTION, "No app you installed is a device admin.", "These can lock or wipe the phone and are harder to uninstall: "),
            if (!notificationListReadable) {
                PhoneSecurityFinding("apps_notifications", "Notification access", CheckResult.UNKNOWN, "This phone doesn't let apps see which apps read notifications.")
            } else {
                list("apps_notifications", "Notification access", user.filter { it.notificationAccess == true }, CheckResult.ATTENTION, "No app you installed reads your notifications.", "These can read every notification, including codes: ")
            },
            list("apps_draw_over", "Draw over other apps", user.filter { it.drawOverApps == true }, CheckResult.INFO, "No app you installed draws over other apps.", "These can show windows on top of other apps: "),
        )
    }

    /** A short label for who installed an app, for the detail text. */
    fun installerLabel(installer: String?): String = when (installer) {
        null -> "no installer recorded"
        PLAY_STORE -> "Play Store"
        else -> installer
    }

    private fun list(id: String, title: String, hits: List<AppFacts>, whenFound: CheckResult, none: String, lead: String): PhoneSecurityFinding {
        if (hits.isEmpty()) return PhoneSecurityFinding(id, title, CheckResult.GOOD, none)
        val names = hits.map { it.label.ifBlank { it.packageName } }.distinct().sortedBy { it.lowercase() }
        val shown = names.take(MAX_NAMES).joinToString(", ")
        val more = if (names.size > MAX_NAMES) ", and ${names.size - MAX_NAMES} more" else ""
        return PhoneSecurityFinding(id, "$title (${names.size})", whenFound, "$lead$shown$more.")
    }
}

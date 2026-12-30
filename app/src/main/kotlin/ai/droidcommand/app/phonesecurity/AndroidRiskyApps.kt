package ai.droidcommand.app.phonesecurity

import ai.droidcommand.security.AppFacts
import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * Reads [AppFacts] for every installed app, for the Phone security page's risky-apps check. This is the one place the
 * app lists all installed packages, which is why the manifest asks for QUERY_ALL_PACKAGES (the owner chose it on
 * 2026-12-30). It only reads what Android shows: who installed each app, its granted install and draw-over switches,
 * and which apps hold accessibility, device admin or notification access. The list stays on the phone; nothing is
 * changed, sent, or run.
 */
object AndroidRiskyApps {
    data class Result(val apps: List<AppFacts>, val notificationListReadable: Boolean)

    private const val PREFS = "phone_security"
    private const val KEY_SEQUENCE = "changed_packages_sequence"
    private const val OP_REQUEST_INSTALL = "android:request_install_packages"
    private const val NOTIFICATION_LISTENERS = "enabled_notification_listeners"

    fun read(context: Context): Result {
        val pm = context.packageManager
        val apps = installed(pm)
        val accessibility = runCatching {
            context.getSystemService(AccessibilityManager::class.java)
                ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.mapNotNull { it.resolveInfo?.serviceInfo?.packageName }?.toSet()
        }.getOrNull().orEmpty()
        val admins = runCatching {
            context.getSystemService(DevicePolicyManager::class.java)?.activeAdmins?.map { it.packageName }?.toSet()
        }.getOrNull().orEmpty()
        val listenersRaw = runCatching { Settings.Secure.getString(context.contentResolver, NOTIFICATION_LISTENERS) }.getOrNull()
        val listeners = listenersRaw?.split(':')?.mapNotNull { ComponentName.unflattenFromString(it)?.packageName }?.toSet()
        val changed = changedSinceLastCheck(context, pm)
        val ops = context.getSystemService(AppOpsManager::class.java)
        val facts = apps.map { a ->
            val requested = requestedPermissions(pm, a.packageName)
            AppFacts(
                packageName = a.packageName,
                label = runCatching { pm.getApplicationLabel(a).toString() }.getOrDefault(a.packageName),
                system = (a.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                installer = installer(pm, a.packageName),
                canInstallApps = if (Manifest.permission.REQUEST_INSTALL_PACKAGES in requested) opAllowed(ops, OP_REQUEST_INSTALL, a) else false,
                accessibility = a.packageName in accessibility,
                deviceAdmin = a.packageName in admins,
                notificationAccess = listeners?.let { a.packageName in it },
                drawOverApps = if (Manifest.permission.SYSTEM_ALERT_WINDOW in requested) opAllowed(ops, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, a) else false,
                newSinceLastCheck = a.packageName in changed,
            )
        }
        return Result(facts, notificationListReadable = listenersRaw != null)
    }

    /** An app the owner installed (not preinstalled, not DroidCommand) and where Android keeps its main APK file. */
    data class UserApp(val packageName: String, val label: String, val apkPath: String?)

    /** The apps the known-bad check fingerprints. Reads only; the files are hashed by [AppFingerprints]. */
    fun userApps(context: Context): List<UserApp> {
        val pm = context.packageManager
        return installed(pm).filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }.map { a ->
            UserApp(a.packageName, runCatching { pm.getApplicationLabel(a).toString() }.getOrDefault(a.packageName), a.sourceDir)
        }
    }

    private fun installed(pm: PackageManager): List<ApplicationInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
    }.getOrDefault(emptyList())

    private fun requestedPermissions(pm: PackageManager, pkg: String): Set<String> = runCatching {
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        }
        info.requestedPermissions?.toSet().orEmpty()
    }.getOrDefault(emptySet())

    private fun installer(pm: PackageManager, pkg: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(pkg)
        }
    }.getOrNull()

    /** Null when Android won't say; then the app is not counted as having the power. */
    private fun opAllowed(ops: AppOpsManager?, op: String, a: ApplicationInfo): Boolean? = runCatching {
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops?.unsafeCheckOpNoThrow(op, a.uid, a.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops?.checkOpNoThrow(op, a.uid, a.packageName)
        } ?: return null
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    /**
     * Packages installed or updated since the last check, from Android's own change counter. The first check only
     * records where the counter is, so it never lists every app as new.
     */
    private fun changedSinceLastCheck(context: Context, pm: PackageManager): Set<String> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getInt(KEY_SEQUENCE, -1)
        val changes = pm.getChangedPackages(if (last < 0) 0 else last)
        if (changes != null) prefs.edit().putInt(KEY_SEQUENCE, changes.sequenceNumber).apply()
        if (last < 0 || changes == null) emptySet() else changes.packageNames.toSet()
    }.getOrDefault(emptySet())
}

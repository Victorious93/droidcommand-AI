package ai.droidcommand.app.phonesecurity

import ai.droidcommand.security.PhoneSecurityFacts
import ai.droidcommand.security.StorageEncryption
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings

/**
 * Reads [PhoneSecurityFacts] with standard Android calls only. None of them needs a permission this app does not
 * already have: the VPN check uses ACCESS_NETWORK_STATE, which the manifest already declares, and the rest need none.
 * Nothing here changes a setting, runs a command, or uses Shizuku, root or the network.
 */
object AndroidPhoneSecurityFacts {
    fun read(context: Context): PhoneSecurityFacts = PhoneSecurityFacts(
        screenLockSet = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull(),
        encryption = encryption(context),
        securityPatch = runCatching { Build.VERSION.SECURITY_PATCH }.getOrNull(),
        developerOptionsOn = globalFlag(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
        usbDebuggingOn = globalFlag(context, Settings.Global.ADB_ENABLED),
        vpnUp = vpnUp(context),
    )

    private fun encryption(context: Context): StorageEncryption = runCatching {
        when (context.getSystemService(DevicePolicyManager::class.java)?.storageEncryptionStatus) {
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER -> StorageEncryption.ACTIVE_PER_USER
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE -> StorageEncryption.ACTIVE
            DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY -> StorageEncryption.ACTIVE_DEFAULT_KEY
            DevicePolicyManager.ENCRYPTION_STATUS_INACTIVE -> StorageEncryption.INACTIVE
            DevicePolicyManager.ENCRYPTION_STATUS_UNSUPPORTED -> StorageEncryption.UNSUPPORTED
            else -> StorageEncryption.UNKNOWN
        }
    }.getOrDefault(StorageEncryption.UNKNOWN)

    private fun globalFlag(context: Context, name: String): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, name, -1).takeIf { it >= 0 }?.let { it != 0 }
    }.getOrNull()

    private fun vpnUp(context: Context): Boolean? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return null
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }.getOrNull()
}

package ai.droidcommand.app.phonesecurity

import ai.droidcommand.security.BatteryHealth
import ai.droidcommand.security.PhoneHealthFacts
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs

/**
 * Reads [PhoneHealthFacts] with standard Android calls that need no permission: the battery's last sticky broadcast
 * (no receiver is kept) and the free space of the phone's own storage. Nothing here changes anything, runs a command,
 * or uses Shizuku, root or the network.
 */
object AndroidPhoneHealthFacts {
    fun read(context: Context): PhoneHealthFacts {
        val battery = runCatching { batteryIntent(context) }.getOrNull()
        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        return PhoneHealthFacts(
            batteryHealth = health(battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1),
            temperatureTenthsC = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE },
            levelPercent = battery?.let { level(it) },
            charging = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 },
            cycleCount = battery?.let { cycles(it) },
            androidSdk = Build.VERSION.SDK_INT,
            storageFreeBytes = stat?.availableBytes,
            storageTotalBytes = stat?.totalBytes,
        )
    }

    private fun batteryIntent(context: Context): Intent? {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        // A null receiver only returns the last sticky broadcast; nothing stays registered.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(null, filter)
        }
    }

    private fun level(i: Intent): Int? {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level < 0 || scale <= 0) null else level * 100 / scale
    }

    private fun cycles(i: Intent): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 }
        } else {
            null
        }

    private fun health(h: Int): BatteryHealth = when (h) {
        BatteryManager.BATTERY_HEALTH_GOOD -> BatteryHealth.GOOD
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> BatteryHealth.OVERHEAT
        BatteryManager.BATTERY_HEALTH_DEAD -> BatteryHealth.DEAD
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> BatteryHealth.OVER_VOLTAGE
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> BatteryHealth.FAILURE
        BatteryManager.BATTERY_HEALTH_COLD -> BatteryHealth.COLD
        else -> BatteryHealth.UNKNOWN
    }
}

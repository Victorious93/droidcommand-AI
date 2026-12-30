package ai.droidcommand.security

/** Battery health as Android's BatteryManager reports it. */
enum class BatteryHealth { GOOD, OVERHEAT, DEAD, OVER_VOLTAGE, FAILURE, COLD, UNKNOWN }

/**
 * What the Phone security page reads about the phone's battery and storage. Null means Android did not say.
 * [temperatureTenthsC] is in tenths of a degree Celsius, as Android reports it. [cycleCount] is only reported on
 * Android 14 and later, and not by every phone.
 */
data class PhoneHealthFacts(
    val batteryHealth: BatteryHealth,
    val temperatureTenthsC: Int?,
    val levelPercent: Int?,
    val charging: Boolean?,
    val cycleCount: Int?,
    val androidSdk: Int,
    val storageFreeBytes: Long?,
    val storageTotalBytes: Long?,
)

/**
 * Turns [PhoneHealthFacts] into findings in plain words. Pure and device-free so it is tested on the JVM.
 *
 * The temperature and free-space limits are this app's own rule of thumb, not an Android or vendor rule.
 */
object PhoneHealthReview {
    const val WARM_TENTHS_C = 400
    const val HOT_TENTHS_C = 450
    const val CYCLE_COUNT_SDK = 34
    private const val GIB = 1024L * 1024 * 1024
    const val STORAGE_LOW_BYTES = 3 * GIB
    const val STORAGE_VERY_LOW_BYTES = 1 * GIB

    fun review(f: PhoneHealthFacts): List<PhoneSecurityFinding> = listOf(
        batteryHealth(f.batteryHealth),
        temperature(f.temperatureTenthsC),
        cycles(f.cycleCount, f.androidSdk),
        storage(f.storageFreeBytes, f.storageTotalBytes),
    )

    private fun batteryHealth(h: BatteryHealth) = when (h) {
        BatteryHealth.GOOD -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.GOOD, "Android reports the battery as good.")
        BatteryHealth.COLD -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.ATTENTION, "Android reports the battery as too cold. Let it warm up before charging.")
        BatteryHealth.OVERHEAT -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.RISK, "Android reports the battery as overheating. Unplug it and let it cool down.")
        BatteryHealth.OVER_VOLTAGE -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.RISK, "Android reports too much voltage. Try another charger and cable.")
        BatteryHealth.DEAD -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.RISK, "Android reports the battery as dead. It likely needs replacing.")
        BatteryHealth.FAILURE -> PhoneSecurityFinding("battery_health", "Battery health", CheckResult.RISK, "Android reports a battery failure.")
        BatteryHealth.UNKNOWN -> unknown("battery_health", "Battery health")
    }

    private fun temperature(t: Int?): PhoneSecurityFinding {
        if (t == null || t < -400 || t > 1000) return unknown("battery_temperature", "Battery temperature")
        val c = "%.1f °C".format(java.util.Locale.ROOT, t / 10.0)
        return when {
            t >= HOT_TENTHS_C -> PhoneSecurityFinding("battery_temperature", "Battery temperature", CheckResult.RISK, "$c, which is hot. Heat wears the battery out faster.")
            t >= WARM_TENTHS_C -> PhoneSecurityFinding("battery_temperature", "Battery temperature", CheckResult.ATTENTION, "$c, which is warm.")
            t < 0 -> PhoneSecurityFinding("battery_temperature", "Battery temperature", CheckResult.ATTENTION, "$c, which is below freezing.")
            else -> PhoneSecurityFinding("battery_temperature", "Battery temperature", CheckResult.GOOD, c)
        }
    }

    private fun cycles(n: Int?, sdk: Int) = when {
        n != null && n >= 0 -> PhoneSecurityFinding("battery_cycles", "Charge cycles", CheckResult.INFO, "$n full charge cycles so far.")
        sdk < CYCLE_COUNT_SDK -> PhoneSecurityFinding("battery_cycles", "Charge cycles", CheckResult.UNKNOWN, "Android shows this from Android 14.")
        else -> PhoneSecurityFinding("battery_cycles", "Charge cycles", CheckResult.UNKNOWN, "This phone doesn't report it.")
    }

    private fun storage(free: Long?, total: Long?): PhoneSecurityFinding {
        if (free == null || total == null || total <= 0 || free < 0 || free > total) return unknown("storage", "Storage")
        val pct = (free * 100 / total).toInt()
        val text = "${gib(free)} free of ${gib(total)} ($pct%)."
        return when {
            free < STORAGE_VERY_LOW_BYTES || pct < 5 -> PhoneSecurityFinding("storage", "Storage", CheckResult.RISK, "$text Updates and apps may fail to install.")
            free < STORAGE_LOW_BYTES || pct < 10 -> PhoneSecurityFinding("storage", "Storage", CheckResult.ATTENTION, "$text Running low.")
            else -> PhoneSecurityFinding("storage", "Storage", CheckResult.GOOD, text)
        }
    }

    private fun gib(b: Long) = "%.1f GB".format(java.util.Locale.ROOT, b / GIB.toDouble())

    private fun unknown(id: String, title: String) =
        PhoneSecurityFinding(id, title, CheckResult.UNKNOWN, "Couldn't check this on this phone.")
}

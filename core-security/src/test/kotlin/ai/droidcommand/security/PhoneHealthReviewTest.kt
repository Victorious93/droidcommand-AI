package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneHealthReviewTest {
    private val gib = 1024L * 1024 * 1024
    private fun facts(
        health: BatteryHealth = BatteryHealth.GOOD,
        temp: Int? = 300,
        cycles: Int? = 120,
        sdk: Int = 34,
        free: Long? = 40 * gib,
        total: Long? = 128 * gib,
    ) = PhoneHealthFacts(health, temp, 80, false, cycles, sdk, free, total)

    private fun find(f: PhoneHealthFacts, id: String) = PhoneHealthReview.review(f).single { it.id == id }

    @Test
    fun healthyPhoneIsAllGood() {
        val all = PhoneHealthReview.review(facts())
        assertEquals(listOf("battery_health", "battery_temperature", "battery_cycles", "storage"), all.map { it.id })
        assertEquals(CheckResult.GOOD, find(facts(), "battery_health").result)
        assertEquals("30.0 °C", find(facts(), "battery_temperature").detail)
        assertEquals("120 full charge cycles so far.", find(facts(), "battery_cycles").detail)
        assertEquals(CheckResult.GOOD, find(facts(), "storage").result)
        assertEquals("40.0 GB free of 128.0 GB (31%).", find(facts(), "storage").detail)
    }

    @Test
    fun badBatteryHealthIsARisk() {
        for (h in listOf(BatteryHealth.OVERHEAT, BatteryHealth.DEAD, BatteryHealth.OVER_VOLTAGE, BatteryHealth.FAILURE)) {
            assertEquals(CheckResult.RISK, find(facts(health = h), "battery_health").result, h.name)
        }
        assertEquals(CheckResult.ATTENTION, find(facts(health = BatteryHealth.COLD), "battery_health").result)
        assertEquals(CheckResult.UNKNOWN, find(facts(health = BatteryHealth.UNKNOWN), "battery_health").result)
    }

    @Test
    fun temperatureLimits() {
        assertEquals(CheckResult.GOOD, find(facts(temp = 399), "battery_temperature").result)
        assertEquals(CheckResult.ATTENTION, find(facts(temp = 400), "battery_temperature").result)
        assertEquals(CheckResult.RISK, find(facts(temp = 450), "battery_temperature").result)
        assertEquals(CheckResult.ATTENTION, find(facts(temp = -15), "battery_temperature").result)
        assertEquals(CheckResult.UNKNOWN, find(facts(temp = null), "battery_temperature").result)
        assertEquals(CheckResult.UNKNOWN, find(facts(temp = 5000), "battery_temperature").result)
    }

    @Test
    fun cycleCountNeedsAndroid14() {
        assertEquals("Android shows this from Android 14.", find(facts(cycles = null, sdk = 33), "battery_cycles").detail)
        assertEquals("This phone doesn't report it.", find(facts(cycles = null, sdk = 35), "battery_cycles").detail)
        assertEquals(CheckResult.UNKNOWN, find(facts(cycles = -1), "battery_cycles").result)
        assertEquals(CheckResult.INFO, find(facts(cycles = 0), "battery_cycles").result)
    }

    @Test
    fun storageLimits() {
        assertEquals(CheckResult.ATTENTION, find(facts(free = 2 * gib, total = 16 * gib), "storage").result) // 12%, under 3 GB
        assertEquals(CheckResult.ATTENTION, find(facts(free = 12 * gib, total = 128 * gib), "storage").result) // 9%
        assertEquals(CheckResult.RISK, find(facts(free = gib / 2, total = 8 * gib), "storage").result) // 6%, under 1 GB
        assertEquals(CheckResult.RISK, find(facts(free = 6 * gib, total = 128 * gib), "storage").result) // 4%
        assertTrue(find(facts(free = gib / 2, total = 8 * gib), "storage").detail.contains("may fail to install"))
        assertEquals(CheckResult.UNKNOWN, find(facts(free = null), "storage").result)
        assertEquals(CheckResult.UNKNOWN, find(facts(free = 10, total = 5), "storage").result)
        assertEquals(CheckResult.UNKNOWN, find(facts(total = 0), "storage").result)
    }
}

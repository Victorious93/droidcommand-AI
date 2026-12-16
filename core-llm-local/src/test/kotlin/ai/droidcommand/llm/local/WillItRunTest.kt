package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WillItRunTest {
    private val mb = 1024L * 1024L

    private fun phone(
        ramGb: Long = 8,
        ramFreeGb: Long = 5,
        storageMb: Long = 4096,
        abis: List<String> = listOf(PhoneProfile.ARM64),
        sdk: Int = 28,
    ) = PhoneProfile(
        totalRamBytes = ramGb * 1024 * mb,
        availableRamBytes = ramFreeGb * 1024 * mb,
        freeStorageBytes = storageMb * mb,
        abis = abis,
        androidSdk = sdk,
    )

    @Test
    fun `a small GGUF on an arm64 phone with room is Good`() {
        val r = WillItRun.assess(100L * mb, 2048, phone())
        assertEquals(WillItRunVerdict.GOOD, r.verdict)
        assertEquals("Good", WillItRun.label(r.verdict))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `a file larger than free storage is Too big`() {
        val r = WillItRun.assess(600L * mb, 2048, phone(storageMb = 500))
        assertEquals(WillItRunVerdict.TOO_BIG, r.verdict)
        assertTrue(r.reason.contains("free"))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `a file that fits only after eating the storage reserve is Tight`() {
        val r = WillItRun.assess(400L * mb, 2048, phone(storageMb = 500))
        assertEquals(WillItRunVerdict.TIGHT, r.verdict)
        assertTrue(r.reason.contains("reserve") || r.reason.contains("free"))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `x86_64 is Tight even when RAM and storage look fine`() {
        val r = WillItRun.assess(100L * mb, 2048, phone(abis = listOf(PhoneProfile.X86_64)))
        assertEquals(WillItRunVerdict.TIGHT, r.verdict)
        assertTrue(r.reason.contains("x86_64"))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `a non-arm64 32-bit ABI is Too big`() {
        val r = WillItRun.assess(100L * mb, 2048, phone(abis = listOf("armeabi-v7a")))
        assertEquals(WillItRunVerdict.TOO_BIG, r.verdict)
        assertTrue(r.reason.contains("arm64"))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `Android older than API 28 is Too big`() {
        val r = WillItRun.assess(100L * mb, 2048, phone(sdk = 26))
        assertEquals(WillItRunVerdict.TOO_BIG, r.verdict)
        assertTrue(r.reason.contains("API 26"))
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `RAM that cannot hold the working set is Too big`() {
        val r = WillItRun.assess(6L * 1024 * mb, 4096, phone(ramGb = 2, ramFreeGb = 1, storageMb = 20_000))
        assertEquals(WillItRunVerdict.TOO_BIG, r.verdict)
        assertTrue(r.reason.contains("This is an estimate."))
    }

    @Test
    fun `every reason line says it is an estimate`() {
        val cases = listOf(
            WillItRun.assess(100L * mb, 2048, phone()),
            WillItRun.assess(400L * mb, 2048, phone(storageMb = 500)),
            WillItRun.assess(600L * mb, 2048, phone(storageMb = 500)),
            WillItRun.assess(100L * mb, 2048, phone(abis = listOf(PhoneProfile.X86_64))),
            WillItRun.assess(100L * mb, 2048, phone(sdk = 26)),
        )
        cases.forEach { assertTrue(it.reason.endsWith("This is an estimate."), it.reason) }
    }
}

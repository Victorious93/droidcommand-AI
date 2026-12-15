package ai.droidcommand.llm.local

/**
 * "Will it run on my phone?" — a rough estimate, not a measurement.
 *
 * Compares the file size and a RAM working-set guess with this phone's RAM and free
 * storage, then the processor (arm64) and Android version. Labels: Good / Tight / Too big.
 * Always says it is an estimate. Does not load the model.
 */
enum class WillItRunVerdict {
    GOOD,
    TIGHT,
    TOO_BIG,
}

data class PhoneProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val freeStorageBytes: Long,
    val abis: List<String>,
    val androidSdk: Int,
    val minSdk: Int = MIN_SDK,
) {
    companion object {
        const val MIN_SDK = 28
        const val ARM64 = "arm64-v8a"
        const val X86_64 = "x86_64"
    }
}

data class WillItRunAssessment(
    val verdict: WillItRunVerdict,
    /** One plain line, sizes in MB, never a path or token. Always notes that this is an estimate. */
    val reason: String,
    val estimatedRamBytes: Long,
)

object WillItRun {
    /** Same reserve the importer keeps so a download that would fail the copy is marked too big here. */
    const val STORAGE_MARGIN_BYTES = 256L * 1024L * 1024L
    private const val MEGABYTE = 1024L * 1024L

    fun assess(
        fileBytes: Long,
        contextTokens: Int,
        phone: PhoneProfile,
        kvBytesPerToken: Long? = null,
    ): WillItRunAssessment {
        val file = fileBytes.coerceAtLeast(0L)
        val ram = RamFit.assess(file, contextTokens, phone.totalRamBytes, phone.availableRamBytes, kvBytesPerToken)
        val storage = storageVerdict(file, phone.freeStorageBytes)
        val cpu = cpuVerdict(phone.abis)
        val sdk = sdkVerdict(phone.androidSdk, phone.minSdk)
        val verdict = worst(ramAsWillItRun(ram.verdict), storage.first, cpu.first, sdk.first)
        val line = when (verdict) {
            WillItRunVerdict.TOO_BIG ->
                firstReason(storage, cpu, sdk, ramAsWillItRun(ram.verdict) to ram.reason)
            WillItRunVerdict.TIGHT ->
                firstReason(storage, cpu, sdk, ramAsWillItRun(ram.verdict) to ram.reason)
            WillItRunVerdict.GOOD ->
                "About ${mb(ram.estimatedBytes)} MB of RAM to run and ${mb(file)} MB on disk; this phone looks like it can take it."
        }
        return WillItRunAssessment(verdict, "$line This is an estimate.", ram.estimatedBytes)
    }

    fun label(verdict: WillItRunVerdict): String = when (verdict) {
        WillItRunVerdict.GOOD -> "Good"
        WillItRunVerdict.TIGHT -> "Tight"
        WillItRunVerdict.TOO_BIG -> "Too big"
    }

    private fun storageVerdict(fileBytes: Long, freeBytes: Long): Pair<WillItRunVerdict, String> {
        val free = freeBytes.coerceAtLeast(0L)
        val need = fileBytes + STORAGE_MARGIN_BYTES
        return when {
            fileBytes > 0L && fileBytes > free ->
                WillItRunVerdict.TOO_BIG to
                    "The file is about ${mb(fileBytes)} MB and this phone has ${mb(free)} MB free."
            fileBytes > 0L && need > free ->
                WillItRunVerdict.TIGHT to
                    "The file is about ${mb(fileBytes)} MB; this phone has ${mb(free)} MB free after a ${mb(STORAGE_MARGIN_BYTES)} MB reserve."
            else ->
                WillItRunVerdict.GOOD to
                    "About ${mb(fileBytes)} MB on disk; ${mb(free)} MB free."
        }
    }

    private fun cpuVerdict(abis: List<String>): Pair<WillItRunVerdict, String> {
        val names = abis.map { it.lowercase() }
        return when {
            names.any { it == PhoneProfile.ARM64 } ->
                WillItRunVerdict.GOOD to "This processor is arm64."
            names.any { it == PhoneProfile.X86_64 } ->
                WillItRunVerdict.TIGHT to
                    "This chip is not arm64 (x86_64). The estimate is for a phone; an emulator may still load a GGUF."
            names.isEmpty() ->
                WillItRunVerdict.TIGHT to "This phone's processor was not reported."
            else ->
                WillItRunVerdict.TOO_BIG to
                    "This processor is not arm64 (${names.first()}). GGUF on this app targets arm64 phones."
        }
    }

    private fun sdkVerdict(androidSdk: Int, minSdk: Int): Pair<WillItRunVerdict, String> =
        if (androidSdk > 0 && androidSdk < minSdk) {
            WillItRunVerdict.TOO_BIG to
                "This Android version is too old (API $androidSdk; this app needs Android 9 / API $minSdk)."
        } else {
            WillItRunVerdict.GOOD to "Android API $androidSdk is new enough."
        }

    private fun ramAsWillItRun(verdict: RamFitVerdict): WillItRunVerdict = when (verdict) {
        RamFitVerdict.FITS -> WillItRunVerdict.GOOD
        RamFitVerdict.TIGHT -> WillItRunVerdict.TIGHT
        RamFitVerdict.TOO_BIG -> WillItRunVerdict.TOO_BIG
    }

    private fun worst(vararg verdicts: WillItRunVerdict): WillItRunVerdict =
        verdicts.maxBy { it.ordinal }

    private fun firstReason(vararg parts: Pair<WillItRunVerdict, String>): String {
        val target = worst(*parts.map { it.first }.toTypedArray())
        return parts.first { it.first == target }.second
    }

    private fun mb(n: Long): Long = (n.coerceAtLeast(0L) + MEGABYTE - 1) / MEGABYTE
}

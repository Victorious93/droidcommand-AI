package ai.droidcommand.root

/**
 * Which root implementation answered `su -v`, as the `su` client itself
 * reports it. Ported from VictorRoot's client check (Victorious93/VictorRoot,
 * `Diagnostics.kt`), which recognizes the version suffixes the real clients
 * print: Magisk `:MAGISKSU`, KernelSU and KernelSU Next `:KernelSU`, APatch
 * `:APatch`. KernelSU and KernelSU Next print the same suffix, so they share
 * one family.
 */
enum class SuClientFamily(val label: String) {
    MAGISK("Magisk"),
    KERNELSU("KernelSU family (includes KernelSU Next)"),
    APATCH("APatch"),
    UNKNOWN("Unrecognized su version response"),
    UNAVAILABLE("su version check unavailable"),
}

/**
 * [version] is only set for a recognized family and only when the part
 * before the colon is purely numeric (e.g. `27.0`); anything else stays
 * `null` so arbitrary client output is never surfaced.
 */
data class SuClientReport(
    val family: SuClientFamily,
    val version: String?,
    /** For [SuClientFamily.UNAVAILABLE] only: why the check could not run, in words safe to show the owner. */
    val reason: String? = null,
)

/** One way to run the `su -v` check. [SuClientDetector] runs it in this process; the Android app routes it through VictorSuite. */
fun interface SuClientCheck {
    fun detect(): SuClientReport
}

private val SU_VERSION_LINE = Regex("[A-Za-z0-9._+() -]{1,96}:(MAGISKSU|KernelSU|APatch)")
private val NUMERIC_VERSION = Regex("[0-9]{1,8}(?:\\.[0-9]{1,8}){0,3}")

/**
 * Pure parser for one `su -v` response. `null` means the check could not
 * run or failed. The client self-identifies, so the result is a label for
 * diagnostics only: it is never an access decision and does not prove root
 * works (that is [RootProvider.isAuthorized]'s job).
 */
fun parseSuClientResponse(raw: String?): SuClientReport {
    if (raw == null) return SuClientReport(SuClientFamily.UNAVAILABLE, null)
    val line = raw.removeSuffix("\n").removeSuffix("\r")
    if (!SU_VERSION_LINE.matches(line) || line.substringBefore(':').isBlank()) {
        return SuClientReport(SuClientFamily.UNKNOWN, null)
    }
    val family = when (line.substringAfter(':')) {
        "MAGISKSU" -> SuClientFamily.MAGISK
        "KernelSU" -> SuClientFamily.KERNELSU
        "APatch" -> SuClientFamily.APATCH
        else -> return SuClientReport(SuClientFamily.UNKNOWN, null)
    }
    val version = line.substringBefore(':').trim().takeIf { NUMERIC_VERSION.matches(it) }
    return SuClientReport(family, version)
}

/**
 * Runs `su -v` once in THIS process and classifies the answer with [parseSuClientResponse]. For the JVM `cli` only: the
 * Android app must not spawn su itself (scripts/ci/check_app_shell_routes.py) and uses a VictorSuite-routed [SuClientCheck].
 *
 * Explicit use only: on a real device, invoking `su` can show the root
 * manager's authorization prompt, so this must never run from a passive or
 * automatic health check (same rule as [RootProvider.checkHealth]'s
 * `probeShell = false` default). A nonzero exit, timeout, cancellation,
 * missing executable or a response longer than [maxResponseChars] all give
 * [SuClientFamily.UNAVAILABLE].
 */
class SuClientDetector(
    private val suExecutable: String = "su",
    private val timeoutMillis: Long = 5_000,
    private val maxResponseChars: Int = 128,
) : SuClientCheck {
    override fun detect(): SuClientReport = detect { false }

    fun detect(isCancelled: () -> Boolean): SuClientReport {
        val result = runProcess(listOf(suExecutable, "-v"), timeoutMillis, isCancelled)
        val raw = (result as? ProcessRunResult.Ran)
            ?.takeIf { it.exitCode == 0 }
            ?.stdout
            ?.takeIf { it.isNotEmpty() && it.length <= maxResponseChars }
        return parseSuClientResponse(raw)
    }
}

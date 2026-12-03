package ai.droidcommand.llm.local

import java.io.File

/** One reading of this process's memory, in bytes. A field is null when it could not be read. */
data class ProcessMemorySample(val hwmBytes: Long?, val rssBytes: Long?)

/** Reads this process's memory. [read] returns null when nothing could be read. */
interface ProcessMemoryProbe {
    fun read(): ProcessMemorySample?

    /**
     * Best effort: restart the process high-water mark so the next [read] reflects only what follows.
     * Returns true only when the reset actually happened.
     */
    fun resetPeak(): Boolean = false
}

/** Parses the text of /proc/self/status. Values there are in kB. */
object ProcStatusParser {
    fun parse(text: String): ProcessMemorySample? {
        val hwm = kb(text, "VmHWM")
        val rss = kb(text, "VmRSS")
        return if (hwm == null && rss == null) null else ProcessMemorySample(hwm, rss)
    }

    private fun kb(text: String, key: String): Long? {
        val line = text.lineSequence().firstOrNull { it.startsWith("$key:") } ?: return null
        val parts = line.substringAfter(':').trim().split(Regex("\\s+"))
        val n = parts.firstOrNull()?.toLongOrNull() ?: return null
        if (n < 0 || (parts.size > 1 && !parts[1].equals("kB", ignoreCase = true))) return null
        if (n > Long.MAX_VALUE / 1024) return null
        return n * 1024L
    }
}

/** Reads /proc/self/status. Returns null (unknown) on any failure, for example off Linux. */
class ProcStatusMemoryProbe(
    private val statusFile: File = File("/proc/self/status"),
    private val clearRefsFile: File = File("/proc/self/clear_refs"),
) : ProcessMemoryProbe {
    override fun read(): ProcessMemorySample? = runCatching { ProcStatusParser.parse(statusFile.readText()) }.getOrNull()

    // Writing "5" resets VmHWM on Linux 4.0+. It is permitted for a process's own file; failure is fine.
    override fun resetPeak(): Boolean = runCatching {
        clearRefsFile.writeText("5")
        true
    }.getOrDefault(false)
}

/** Decides the peak resident bytes seen during one model load from a before and an after reading. */
object LoadPeak {
    /**
     * [resetWorked]: the high-water mark was restarted before the load, so [after] alone is the load's peak.
     * Otherwise VmHWM covers the whole process life, so it only tells us the load's peak when the load raised it.
     * Returns null (unknown) when the peak cannot be attributed to the load.
     */
    fun peakBytes(before: ProcessMemorySample?, after: ProcessMemorySample?, resetWorked: Boolean): Long? {
        val afterHwm = after?.hwmBytes?.takeIf { it > 0L } ?: return null
        if (resetWorked) return afterHwm
        val beforeHwm = before?.hwmBytes ?: return null
        return if (afterHwm > beforeHwm) afterHwm else null
    }
}

/** Create just before a load and call [finish] right after it. */
class LoadPeakSession(private val probe: ProcessMemoryProbe) {
    private val resetWorked: Boolean = runCatching { probe.resetPeak() }.getOrDefault(false)
    private val before: ProcessMemorySample? = runCatching { probe.read() }.getOrNull()

    fun finish(): Long? = LoadPeak.peakBytes(before, runCatching { probe.read() }.getOrNull(), resetWorked)
}

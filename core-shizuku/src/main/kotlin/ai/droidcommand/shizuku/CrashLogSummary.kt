package ai.droidcommand.shizuku

/**
 * Picks the last few Java crashes of one package out of `logcat -b crash -d` output (default
 * `threadtime` format). Only `AndroidRuntime` lines from the crashing process are kept, each crash
 * and each line is bounded, and other apps' crashes never leave the privileged process. Native
 * crashes (tombstones) are not read. Pure, so it is tested on the JVM.
 */
object CrashLogSummary {
    const val MAX_CRASHES = 3
    const val MAX_LINES_PER_CRASH = 40
    const val MAX_LINE_CHARS = 300

    // "12-22 10:00:00.123  1234  1234 E AndroidRuntime: message"
    private val THREADTIME = Regex("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+)\\s+(\\d+)\\s+\\d+\\s+[VDIWEFA]\\s+(\\S+?)\\s*: ?(.*)$")
    private const val TAG = "AndroidRuntime"
    private const val FATAL = "FATAL EXCEPTION:"
    private val PROCESS = Regex("^Process: ([^,\\s]+),")

    private class Crash(val time: String, val pid: String) {
        var process: String? = null
        val lines = mutableListOf<String>()
        var dropped = 0
    }

    fun from(packageName: String, logcat: String): String {
        val crashes = mutableListOf<Crash>()
        var current: Crash? = null
        for (raw in logcat.lineSequence()) {
            val m = THREADTIME.find(raw) ?: continue
            val (time, pid, tag, message) = m.destructured
            if (tag != TAG) continue
            if (message.startsWith(FATAL)) {
                current = Crash(time, pid).also { crashes += it }
            }
            val crash = current ?: continue
            if (pid != crash.pid) continue
            if (crash.process == null) PROCESS.find(message)?.let { crash.process = it.groupValues[1] }
            if (crash.lines.size < MAX_LINES_PER_CRASH) crash.lines += clip(message) else crash.dropped++
        }
        val mine = crashes.filter { c -> c.process.let { it == packageName || it?.startsWith("$packageName:") == true } }
        val shown = mine.takeLast(MAX_CRASHES)
        val out = mutableListOf("package=$packageName", "crashes=${mine.size}" + if (mine.size > shown.size) " (showing the last ${shown.size})" else "")
        for (c in shown) {
            out += "--- ${c.time}"
            out += c.lines
            if (c.dropped > 0) out += "(${c.dropped} more lines not shown)"
        }
        return out.joinToString("\n")
    }

    private fun clip(line: String): String =
        if (line.length <= MAX_LINE_CHARS) line else line.take(MAX_LINE_CHARS) + "…"
}

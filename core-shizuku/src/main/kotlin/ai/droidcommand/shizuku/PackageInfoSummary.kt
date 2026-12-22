package ai.droidcommand.shizuku

/**
 * Turns `dumpsys package <name>` output into a short, fixed summary. Only named fields from the
 * package's own `Package [<name>]` block are kept, so permissions, signatures, paths and component
 * tables never leave the privileged process. Pure, so it is tested on the JVM.
 */
object PackageInfoSummary {
    const val MAX_LINE_CHARS = 200
    private const val MAX_USERS = 8

    private val FIELD_PREFIXES = listOf(
        "versionCode=",
        "versionName=",
        "firstInstallTime=",
        "lastUpdateTime=",
        "installerPackageName=",
    )

    private val USER_LINE = Regex("^User (\\d+):")
    private val USER_FIELDS = listOf("installed", "hidden", "suspended", "stopped", "enabled")

    /** Returns null when the output has no block for [packageName]. */
    fun from(packageName: String, dumpsys: String): String? {
        val lines = dumpsys.lines()
        val header = "Package [$packageName]"
        val start = lines.indexOfFirst { it.trimStart().startsWith(header) }
        if (start < 0) return null
        val headerIndent = indent(lines[start])
        val out = mutableListOf("package=$packageName")
        val seenFields = mutableSetOf<String>()
        var users = 0
        for (i in start + 1 until lines.size) {
            val raw = lines[i]
            if (raw.isBlank()) continue
            if (indent(raw) <= headerIndent) break
            val line = raw.trim()
            val prefix = FIELD_PREFIXES.firstOrNull { line.startsWith(it) }
            if (prefix != null && seenFields.add(prefix)) {
                out += clip(line)
                continue
            }
            val user = USER_LINE.find(line)
            if (user != null && users < MAX_USERS) {
                users++
                val tokens = line.split(' ').filter { tok -> USER_FIELDS.any { tok.startsWith("$it=") } }
                out += clip("user ${user.groupValues[1]}: ${tokens.joinToString(" ")}".trimEnd())
            }
        }
        return out.joinToString("\n")
    }

    private fun indent(line: String): Int = line.length - line.trimStart().length

    private fun clip(line: String): String =
        if (line.length <= MAX_LINE_CHARS) line else line.take(MAX_LINE_CHARS) + "…"
}

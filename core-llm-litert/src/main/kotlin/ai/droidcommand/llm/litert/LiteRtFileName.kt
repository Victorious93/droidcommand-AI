package ai.droidcommand.llm.litert

import java.net.URLDecoder

/**
 * Decides whether a picker display name, content URI path, or filesystem path refers to a `.litertlm`
 * file. Android's Storage Access Framework often returns a display name without the extension, so
 * callers try every candidate rather than the display name alone.
 */
object LiteRtFileName {
    const val EXTENSION = ".litertlm"

    fun looksLikeLitertlm(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val trimmed = value.trim()
        if (endsWithExt(trimmed)) return true
        val decoded = decode(trimmed)
        if (decoded != trimmed && endsWithExt(decoded)) return true
        val segment = lastSegment(decoded)
        return segment != decoded && endsWithExt(segment)
    }

    fun resolve(vararg candidates: String?): String? {
        for (raw in candidates) {
            if (raw.isNullOrBlank()) continue
            val decoded = decode(raw.trim())
            val segment = lastSegment(decoded)
            if (endsWithExt(segment)) return sanitize(segment)
            if (endsWithExt(decoded)) return sanitize(lastSegment(decoded))
        }
        return null
    }

    fun displayLabel(fileName: String): String {
        val stem = if (endsWithExt(fileName)) fileName.dropLast(EXTENSION.length) else fileName
        return stem.map { if (it.isISOControl() || it == '\t') ' ' else it }
            .joinToString("")
            .trim()
            .take(MAX_LABEL_CHARS)
            .ifEmpty { "Faster-engine model" }
    }

    private fun endsWithExt(value: String): Boolean = value.endsWith(EXTENSION, ignoreCase = true)

    private fun lastSegment(value: String): String {
        val cut = value.replace('\\', '/').substringAfterLast('/')
        return cut.substringAfterLast(':')
    }

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value.replace('+', ' '), Charsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }

    private fun sanitize(name: String): String {
        val bare = name.replace('\\', '/').substringAfterLast('/')
        val cleaned = buildString(bare.length) {
            for (ch in bare) {
                when {
                    ch.isISOControl() -> Unit
                    ch == '/' || ch == '\\' -> Unit
                    else -> append(ch)
                }
            }
        }.trim()
        return cleaned
    }

    private const val MAX_LABEL_CHARS = 80
}

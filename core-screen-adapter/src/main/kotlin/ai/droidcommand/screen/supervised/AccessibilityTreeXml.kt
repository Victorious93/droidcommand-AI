package ai.droidcommand.screen.supervised

/**
 * A framework-free copy of one Android `AccessibilityNodeInfo`, taken by the
 * `:app` accessibility service. Keeping it plain data lets the JVM tests pin
 * exactly what reaches the model.
 */
data class A11yNodeSnapshot(
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val resourceId: String = "",
    val packageName: String = "",
    val password: Boolean = false,
    val clickable: Boolean = false,
    val focusable: Boolean = false,
    val scrollable: Boolean = false,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val children: List<A11yNodeSnapshot> = emptyList(),
    val focused: Boolean = false,
    val editable: Boolean = false,
)

/**
 * Writes an accessibility tree in the same XML shape `uiautomator dump`
 * produces, so [UiDumpParser], [HandBackDetector], [StepPlanner] and the
 * recording matcher treat both screen backends the same way.
 *
 * Safety properties (JVM-tested):
 * - a password node's text is never written, whatever the framework returned;
 * - output always stays under [SupervisedLimits.MAX_DUMP_CHARS] and is always
 *   well-formed XML: nodes past the budget are dropped and the root is marked
 *   `truncated="true"` so the run is told the screen was cut short;
 * - characters XML 1.0 cannot carry are removed, and every attribute is escaped.
 */
object AccessibilityTreeXml {
    const val MAX_DEPTH = 64
    const val MAX_TEXT_CHARS = 400
    private const val CLOSE_TAG = "</node>"
    private const val HEADER = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"

    fun toXml(root: A11yNodeSnapshot?, maxChars: Int = SupervisedLimits.MAX_DUMP_CHARS): String {
        val body = StringBuilder()
        // Room for the header, the root element and its close tag.
        val budget = maxChars - HEADER.length - 96
        val state = WriteState(budget)
        if (root != null) write(root, index = 0, depth = 0, out = body, state = state)
        val truncatedAttr = if (state.truncated) " truncated=\"true\"" else ""
        return buildString {
            append(HEADER)
            append("<hierarchy rotation=\"0\"")
            append(truncatedAttr)
            append('>')
            append(body)
            append("</hierarchy>")
        }
    }

    private class WriteState(val budget: Int) {
        var truncated = false
    }

    private fun write(node: A11yNodeSnapshot, index: Int, depth: Int, out: StringBuilder, state: WriteState) {
        if (state.truncated) return
        if (depth >= MAX_DEPTH) {
            state.truncated = true
            return
        }
        val open = openTag(node, index)
        // Every node still open (this one included) owes a close tag; reserve room for all of them.
        if (out.length + open.length + (depth + 1) * CLOSE_TAG.length > state.budget) {
            state.truncated = true
            return
        }
        out.append(open)
        node.children.forEachIndexed { i, child -> write(child, i, depth + 1, out, state) }
        out.append(CLOSE_TAG)
    }

    private fun openTag(node: A11yNodeSnapshot, index: Int): String = buildString {
        append("<node index=\"").append(index).append('"')
        attr("text", if (node.password) "" else node.text)
        attr("resource-id", node.resourceId)
        attr("class", node.className)
        attr("package", node.packageName)
        attr("content-desc", if (node.password) "" else node.contentDescription)
        append(" clickable=\"").append(node.clickable).append('"')
        if (node.focused) attr("focused", "true")
        if (node.editable || node.className.endsWith("EditText")) attr("editable", node.editable.toString())
        append(" focusable=\"").append(node.focusable).append('"')
        append(" scrollable=\"").append(node.scrollable).append('"')
        append(" password=\"").append(node.password).append('"')
        append(" bounds=\"[${node.left},${node.top}][${node.right},${node.bottom}]\"")
        append('>')
    }

    private fun StringBuilder.attr(name: String, value: String) {
        append(' ').append(name).append("=\"").append(escape(value.take(MAX_TEXT_CHARS))).append('"')
    }

    internal fun escape(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\'' -> sb.append("&apos;")
                // Newlines and tabs would be normalised to spaces by the parser anyway; write them as spaces.
                c == '\n' || c == '\r' || c == '\t' -> sb.append(' ')
                Character.isHighSurrogate(c) && i + 1 < value.length && Character.isLowSurrogate(value[i + 1]) -> {
                    sb.append(c).append(value[i + 1])
                    i++
                }
                Character.isSurrogate(c) -> Unit // lone surrogate: not representable in XML
                c < ' ' || c == '￾' || c == '￿' -> Unit // control characters XML 1.0 forbids
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}

/**
 * Finger path for a scroll step, scaled to the screen so it works on any size
 * (the values match the Shizuku backend's 1080x1920 swipe proportions).
 * Returns x1, y1, x2, y2.
 */
object ScrollGesture {
    fun path(direction: ScrollDirection, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "screen size must be positive" }
        val midX = width / 2
        val midY = height / 2
        val low = (height * 0.73).toInt()
        val high = (height * 0.26).toInt()
        val left = (width * 0.19).toInt()
        val right = (width * 0.81).toInt()
        return when (direction) {
            ScrollDirection.DOWN -> intArrayOf(midX, low, midX, high)
            ScrollDirection.UP -> intArrayOf(midX, high, midX, low)
            ScrollDirection.LEFT -> intArrayOf(left, midY, right, midY)
            ScrollDirection.RIGHT -> intArrayOf(right, midY, left, midY)
        }
    }
}

/**
 * Uses the first backend that is available right now, in the order given.
 * `:app` lists the accessibility service before Shizuku: it is the
 * lower-privilege path (the repo's least-privilege order puts Accessibility
 * ahead of Shizuku, ADB and root). Every backend sits behind the same
 * [SupervisedRun] approval gate; this class adds no way to act without it.
 */
class FirstAvailablePhoneScreenAccess(
    private val backends: List<PhoneScreenAccess>,
    private val message: String = SupervisedLimits.UNAVAILABLE_MESSAGE,
) : PhoneScreenAccess {
    private fun current(): PhoneScreenAccess? = backends.firstOrNull { runCatching { it.isAvailable() }.getOrDefault(false) }

    override fun forStep(): PhoneScreenAccess? = current()

    override fun capturePreview(): CaptureResult = current()?.capturePreview() ?: CaptureResult.Failed(message)

    override fun isAvailable(): Boolean = current() != null

    override fun unavailableMessage(): String = message

    override fun capture(): CaptureResult = current()?.capture() ?: CaptureResult.Failed(message)

    override fun perform(action: PhoneAction, timeoutMs: Long): PerformResult =
        current()?.perform(action, timeoutMs) ?: PerformResult.Failed(message)
}

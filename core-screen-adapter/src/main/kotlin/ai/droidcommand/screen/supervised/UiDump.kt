package ai.droidcommand.screen.supervised

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

data class LabeledElement(
    val id: Int,
    val text: String,
    val contentDescription: String,
    val className: String,
    val resourceId: String,
    val packageName: String,
    val password: Boolean,
    val clickable: Boolean,
    val centerX: Int,
    val centerY: Int,
    val bounds: String,
) {
    fun displayLabel(): String {
        val visible = text.ifBlank { contentDescription }.ifBlank { resourceId.substringAfterLast('/') }
        return visible.ifBlank { className.substringAfterLast('.') }.ifBlank { "element" }
    }
}

data class ScreenObservation(
    val packageName: String,
    val elements: List<LabeledElement>,
    val rawXml: String,
    val screenshotPath: String? = null,
    val capturedAtMs: Long = 0L,
    val truncated: Boolean = false,
) {
    fun element(id: Int): LabeledElement? = elements.firstOrNull { it.id == id }

    fun labelledForModel(): String = buildString {
        appendLine("Foreground app: ${packageName.ifBlank { "(unknown)" }}")
        if (truncated) appendLine("Warning: the screen dump was truncated; prefer handing back.")
        if (elements.isEmpty()) {
            appendLine("No labelled elements.")
            return@buildString
        }
        for (el in elements) {
            append('#')
            append(el.id)
            append(" [")
            append(el.className.substringAfterLast('.').ifBlank { el.className })
            append("] ")
            append(el.displayLabel())
            if (el.password) append(" (password field)")
            if (el.clickable) append(" tap")
            append(" at ")
            append(el.centerX)
            append(',')
            append(el.centerY)
            appendLine()
        }
    }
}

object UiDumpParser {
    private val BOUNDS = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")

    fun parse(xml: String, capturedAtMs: Long = 0L, screenshotPath: String? = null): ScreenObservation {
        val clipped = if (xml.length > SupervisedLimits.MAX_DUMP_CHARS) {
            xml.take(SupervisedLimits.MAX_DUMP_CHARS)
        } else {
            xml
        }
        val truncated = clipped.length < xml.length
        if (clipped.isBlank()) {
            return ScreenObservation("", emptyList(), clipped, screenshotPath, capturedAtMs, truncated)
        }
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            }
            val document = factory.newDocumentBuilder().parse(clipped.byteInputStream())
            val collected = mutableListOf<RawNode>()
            walk(document.documentElement, collected)
            val packageName = collected.map { it.packageName }.firstOrNull { it.isNotBlank() }.orEmpty()
            val elements = label(collected)
            // The accessibility backend marks the root when it dropped nodes to stay under the size limit.
            val cutByWriter = document.documentElement?.getAttribute("truncated") == "true"
            ScreenObservation(packageName, elements, clipped, screenshotPath, capturedAtMs, truncated || cutByWriter)
        } catch (_: Exception) {
            ScreenObservation("", emptyList(), clipped, screenshotPath, capturedAtMs, truncated = true)
        }
    }

    private data class RawNode(
        val text: String,
        val contentDescription: String,
        val className: String,
        val resourceId: String,
        val packageName: String,
        val password: Boolean,
        val clickable: Boolean,
        val focusable: Boolean,
        val scrollable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val bounds: String,
    ) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
        val interesting: Boolean
            get() = clickable || password || scrollable ||
                text.isNotBlank() || contentDescription.isNotBlank() ||
                className.contains("EditText", ignoreCase = true)
    }

    private fun walk(element: Element?, into: MutableList<RawNode>) {
        if (element == null) return
        if (element.tagName == "node") {
            val boundsRaw = element.getAttribute("bounds")
            val bounds = BOUNDS.find(boundsRaw)
            into += RawNode(
                text = element.getAttribute("text"),
                contentDescription = element.getAttribute("content-desc"),
                className = element.getAttribute("class"),
                resourceId = element.getAttribute("resource-id"),
                packageName = element.getAttribute("package"),
                password = element.getAttribute("password") == "true",
                clickable = element.getAttribute("clickable") == "true",
                focusable = element.getAttribute("focusable") == "true",
                scrollable = element.getAttribute("scrollable") == "true",
                left = bounds?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                top = bounds?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                right = bounds?.groupValues?.get(3)?.toIntOrNull() ?: 0,
                bottom = bounds?.groupValues?.get(4)?.toIntOrNull() ?: 0,
                bounds = boundsRaw,
            )
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) walk(n as Element, into)
        }
    }

    private fun label(nodes: List<RawNode>): List<LabeledElement> {
        var next = 1
        return nodes.filter { it.interesting }.map { n ->
            LabeledElement(
                id = next++,
                text = n.text,
                contentDescription = n.contentDescription,
                className = n.className,
                resourceId = n.resourceId,
                packageName = n.packageName,
                password = n.password,
                clickable = n.clickable,
                centerX = n.centerX,
                centerY = n.centerY,
                bounds = n.bounds,
            )
        }
    }
}

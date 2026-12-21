package ai.droidcommand.llm

/**
 * Splits local-model `<think>…</think>` blocks out of generated text so the
 * reasoning never appears as the answer.
 *
 * Handles tags split across stream chunks, several blocks in one reply, and an
 * unclosed `<think>` at the end of the stream (the remainder is reasoning).
 * Matching is the literal tags used by Qwen3 / DeepSeek-R1, not a generic XML
 * parser: nested or mismatched tags are treated as ordinary text.
 */
class ThinkTagSplitter {
    data class Piece(val text: String = "", val reasoning: String = "") {
        val isEmpty: Boolean get() = text.isEmpty() && reasoning.isEmpty()
    }

    private var thinking = false
    private val hold = StringBuilder()
    private val answer = StringBuilder()
    private val thought = StringBuilder()

    fun answer(): String = answer.toString()

    fun reasoning(): String? = thought.toString().ifBlank { null }

    fun feed(chunk: String): Piece {
        if (chunk.isEmpty()) return Piece()
        hold.append(chunk)
        return drain(finishing = false)
    }

    fun finish(): Piece = drain(finishing = true)

    companion object {
        const val OPEN = "<think>"
        const val CLOSE = "</think>"

        /** Non-streaming split of a complete model reply. */
        fun split(full: String): Piece {
            val splitter = ThinkTagSplitter()
            val first = splitter.feed(full)
            val rest = splitter.finish()
            return Piece(first.text + rest.text, first.reasoning + rest.reasoning)
        }
    }

    private fun drain(finishing: Boolean): Piece {
        val textOut = StringBuilder()
        val reasonOut = StringBuilder()
        while (hold.isNotEmpty()) {
            val tag = if (thinking) CLOSE else OPEN
            val s = hold.toString()
            val idx = s.indexOf(tag)
            if (idx >= 0) {
                emit(s.substring(0, idx), textOut, reasonOut)
                hold.delete(0, idx + tag.length)
                val opening = !thinking
                thinking = !thinking
                if (opening && thought.isNotEmpty()) {
                    if (thought.last() != '\n') thought.append('\n')
                    reasonOut.append('\n')
                }
                continue
            }
            if (finishing) {
                emit(s, textOut, reasonOut)
                hold.clear()
                break
            }
            val keep = heldPrefixLength(s, tag)
            val emitLen = s.length - keep
            if (emitLen <= 0) break
            emit(s.substring(0, emitLen), textOut, reasonOut)
            hold.delete(0, emitLen)
        }
        return Piece(textOut.toString(), reasonOut.toString())
    }

    private fun emit(value: String, textOut: StringBuilder, reasonOut: StringBuilder) {
        if (value.isEmpty()) return
        if (thinking) {
            thought.append(value)
            reasonOut.append(value)
        } else {
            answer.append(value)
            textOut.append(value)
        }
    }

    private fun heldPrefixLength(s: String, tag: String): Int {
        val max = minOf(s.length, tag.length - 1)
        for (n in max downTo 1) {
            if (tag.startsWith(s.substring(s.length - n))) return n
        }
        return 0
    }
}

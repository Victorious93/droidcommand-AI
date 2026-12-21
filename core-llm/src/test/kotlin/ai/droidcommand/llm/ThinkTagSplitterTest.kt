package ai.droidcommand.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThinkTagSplitterTest {
    @Test
    fun `a closed think block is split from the answer`() {
        val piece = ThinkTagSplitter.split("<think>plan</think>hello")
        assertEquals("hello", piece.text)
        assertEquals("plan", piece.reasoning)
    }

    @Test
    fun `text with no think tags is unchanged`() {
        val piece = ThinkTagSplitter.split("just the answer")
        assertEquals("just the answer", piece.text)
        assertEquals("", piece.reasoning)
    }

    @Test
    fun `an unclosed think block at end of stream is all reasoning`() {
        val piece = ThinkTagSplitter.split("intro <think>still thinking")
        assertEquals("intro ", piece.text)
        assertEquals("still thinking", piece.reasoning)
    }

    @Test
    fun `several think blocks are collected and the answers concatenated`() {
        val piece = ThinkTagSplitter.split("<think>one</think>A<think>two</think>B")
        assertEquals("AB", piece.text)
        assertEquals("one\ntwo", piece.reasoning)
    }

    @Test
    fun `open tag split across chunks is not leaked into the answer`() {
        val splitter = ThinkTagSplitter()
        val seenText = StringBuilder()
        val seenReason = StringBuilder()
        fun take(chunk: String) {
            val piece = splitter.feed(chunk)
            seenText.append(piece.text)
            seenReason.append(piece.reasoning)
        }
        take("He")
        take("llo <th")
        take("ink>hid")
        take("den</th")
        take("ink> wor")
        take("ld")
        val rest = splitter.finish()
        seenText.append(rest.text)
        seenReason.append(rest.reasoning)
        assertEquals("Hello  world", seenText.toString())
        assertEquals("hidden", seenReason.toString())
        assertEquals("Hello  world", splitter.answer())
        assertEquals("hidden", splitter.reasoning())
        assertFalseLeak("<think>", seenText.toString())
        assertFalseLeak("</think>", seenText.toString())
    }

    @Test
    fun `close tag split across chunks stays in reasoning until complete`() {
        val splitter = ThinkTagSplitter()
        val pieces = listOf("<thi", "nk>abc", "</t", "hink>", "done")
        val text = StringBuilder()
        val reason = StringBuilder()
        for (chunk in pieces) {
            val piece = splitter.feed(chunk)
            text.append(piece.text)
            reason.append(piece.reasoning)
        }
        val rest = splitter.finish()
        assertEquals("done", text.toString() + rest.text)
        assertEquals("abc", reason.toString() + rest.reasoning)
    }

    @Test
    fun `a less-than that is not a think tag is answer text`() {
        val piece = ThinkTagSplitter.split("1 < 2 and 3 > 2")
        assertEquals("1 < 2 and 3 > 2", piece.text)
        assertEquals("", piece.reasoning)
    }

    @Test
    fun `partial open tag at end of stream is answer text`() {
        val piece = ThinkTagSplitter.split("almost <thin")
        assertEquals("almost <thin", piece.text)
        assertEquals("", piece.reasoning)
    }

    @Test
    fun `empty think blocks do not become reasoning`() {
        val splitter = ThinkTagSplitter()
        splitter.feed("<think></think>ok")
        splitter.finish()
        assertEquals("ok", splitter.answer())
        assertNull(splitter.reasoning())
    }

    @Test
    fun `unclosed think across chunks is reasoning on finish`() {
        val splitter = ThinkTagSplitter()
        val text = StringBuilder()
        val reason = StringBuilder()
        for (chunk in listOf("go <th", "ink>still ", "thinking")) {
            val piece = splitter.feed(chunk)
            text.append(piece.text)
            reason.append(piece.reasoning)
        }
        val rest = splitter.finish()
        assertEquals("go ", text.toString() + rest.text)
        assertEquals("still thinking", reason.toString() + rest.reasoning)
        assertEquals("go ", splitter.answer())
        assertEquals("still thinking", splitter.reasoning())
    }

    @Test
    fun `held prefix of open tag is flushed on finish`() {
        val splitter = ThinkTagSplitter()
        val mid = splitter.feed("say <th")
        assertEquals("say ", mid.text)
        assertEquals("", mid.reasoning)
        val rest = splitter.finish()
        assertEquals("<th", rest.text)
        assertEquals("say <th", splitter.answer())
        assertNull(splitter.reasoning())
    }

    private fun assertFalseLeak(tag: String, text: String) {
        assertTrue(!text.contains(tag), "raw tag leaked into answer: $text")
    }
}

package ai.droidcommand.generatedui

/**
 * A tiny JSON reader for untrusted model output. Duplicate keys, trailing junk, deep nesting
 * and oversized input are rejected. Numbers, null and booleans are parsed so the card schema
 * can refuse them explicitly rather than treating them as missing.
 */
internal sealed class JsonVal {
    data class Obj(val entries: LinkedHashMap<String, JsonVal>) : JsonVal()
    data class Arr(val items: List<JsonVal>) : JsonVal()
    data class Str(val value: String) : JsonVal()
    data class Bool(val value: Boolean) : JsonVal()
    data class Num(val raw: String) : JsonVal()
    data object Null : JsonVal()
}

internal class JsonReadException(message: String) : Exception(message)

internal object StrictJson {
    private const val MAX_DEPTH = 4
    private const val MAX_KEYS = 8
    private const val MAX_ARRAY = 8
    private const val MAX_STRING = 240

    fun parse(text: String): JsonVal {
        val reader = Reader(text)
        val value = reader.value(depth = 0)
        reader.skipSpace()
        if (!reader.done()) throw JsonReadException("trailing junk after JSON")
        return value
    }

    private class Reader(private val text: String) {
        private var i = 0

        fun done(): Boolean = i >= text.length

        fun skipSpace() {
            while (i < text.length && text[i] in " \t\r\n") i++
        }

        fun value(depth: Int): JsonVal {
            if (depth > MAX_DEPTH) throw JsonReadException("JSON nested too deeply")
            skipSpace()
            if (i >= text.length) throw JsonReadException("unexpected end of JSON")
            return when (val c = text[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> JsonVal.Str(string())
                't' -> keyword("true", JsonVal.Bool(true))
                'f' -> keyword("false", JsonVal.Bool(false))
                'n' -> keyword("null", JsonVal.Null)
                '-', in '0'..'9' -> number()
                else -> throw JsonReadException("unexpected '$c'")
            }
        }

        private fun obj(depth: Int): JsonVal.Obj {
            expect('{')
            val entries = LinkedHashMap<String, JsonVal>()
            skipSpace()
            if (peek('}')) {
                expect('}')
                return JsonVal.Obj(entries)
            }
            while (true) {
                skipSpace()
                if (i >= text.length || text[i] != '"') throw JsonReadException("object key must be a string")
                val key = string()
                if (key in entries) throw JsonReadException("duplicate key '$key'")
                if (entries.size >= MAX_KEYS) throw JsonReadException("too many object keys")
                skipSpace()
                expect(':')
                entries[key] = value(depth + 1)
                skipSpace()
                when {
                    peek(',') -> {
                        expect(',')
                        skipSpace()
                        if (peek('}')) throw JsonReadException("trailing comma")
                    }
                    peek('}') -> {
                        expect('}')
                        return JsonVal.Obj(entries)
                    }
                    else -> throw JsonReadException("expected comma or end of object")
                }
            }
        }

        private fun arr(depth: Int): JsonVal.Arr {
            expect('[')
            val items = mutableListOf<JsonVal>()
            skipSpace()
            if (peek(']')) {
                expect(']')
                return JsonVal.Arr(items)
            }
            while (true) {
                if (items.size >= MAX_ARRAY) throw JsonReadException("array too long")
                items += value(depth + 1)
                skipSpace()
                when {
                    peek(',') -> {
                        expect(',')
                        skipSpace()
                        if (peek(']')) throw JsonReadException("trailing comma")
                    }
                    peek(']') -> {
                        expect(']')
                        return JsonVal.Arr(items)
                    }
                    else -> throw JsonReadException("expected comma or end of array")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (i < text.length) {
                when (val c = text[i++]) {
                    '"' -> {
                        if (out.length > MAX_STRING) throw JsonReadException("string too long")
                        return out.toString()
                    }
                    '\\' -> {
                        if (i >= text.length) throw JsonReadException("unterminated escape")
                        out.append(escape())
                    }
                    in '\u0000'..'\u001F' -> throw JsonReadException("unescaped control character")
                    else -> {
                        if (out.length >= MAX_STRING) throw JsonReadException("string too long")
                        out.append(c)
                    }
                }
            }
            throw JsonReadException("unterminated string")
        }

        private fun escape(): Char {
            return when (val c = text[i++]) {
                '"', '\\', '/' -> c
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (i + 4 > text.length) throw JsonReadException("truncated unicode escape")
                    val hex = text.substring(i, i + 4)
                    i += 4
                    val code = hex.toIntOrNull(16) ?: throw JsonReadException("bad unicode escape")
                    if (code < 0x20) throw JsonReadException("unicode escape of a control character")
                    code.toChar()
                }
                else -> throw JsonReadException("unknown escape")
            }
        }

        private fun number(): JsonVal.Num {
            val start = i
            if (peek('-')) i++
            if (i >= text.length || text[i] !in '0'..'9') throw JsonReadException("bad number")
            if (text[i] == '0') {
                i++
            } else {
                while (i < text.length && text[i] in '0'..'9') i++
            }
            if (peek('.')) {
                i++
                if (i >= text.length || text[i] !in '0'..'9') throw JsonReadException("bad number")
                while (i < text.length && text[i] in '0'..'9') i++
            }
            if (i < text.length && (text[i] == 'e' || text[i] == 'E')) {
                i++
                if (i < text.length && (text[i] == '+' || text[i] == '-')) i++
                if (i >= text.length || text[i] !in '0'..'9') throw JsonReadException("bad number")
                while (i < text.length && text[i] in '0'..'9') i++
            }
            return JsonVal.Num(text.substring(start, i))
        }

        private fun keyword(word: String, value: JsonVal): JsonVal {
            if (i + word.length > text.length || text.substring(i, i + word.length) != word) {
                throw JsonReadException("expected $word")
            }
            i += word.length
            return value
        }

        private fun expect(c: Char) {
            skipSpace()
            if (i >= text.length || text[i] != c) throw JsonReadException("expected '$c'")
            i++
        }

        private fun peek(c: Char): Boolean = i < text.length && text[i] == c
    }
}

package ai.droidcommand.victoriousos

/** Strict, size-limited JSON so this adapter has no third-party dependency. Mirrors service-core's codec. */
internal object JsonLite {
    const val MAX_BYTES = 256 * 1024
    const val MAX_DEPTH = 32

    fun parse(text: String): Any? {
        if (text.length > MAX_BYTES) throw ContractException("JSON too large")
        val p = P(text)
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) throw ContractException("trailing JSON")
        return v
    }

    fun write(v: Any?): String = StringBuilder().also { w(it, v) }.toString()

    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw ContractException("expected object")

    fun str(m: Map<String, Any?>, k: String): String = m[k] as? String ?: throw ContractException("expected string $k")
    fun strOrNull(m: Map<String, Any?>, k: String): String? = m[k]?.let { it as? String ?: throw ContractException("expected string $k") }
    fun longOrNull(m: Map<String, Any?>, k: String): Long? = m[k]?.let { it as? Long ?: throw ContractException("expected integer $k") }
    fun intOrNull(m: Map<String, Any?>, k: String): Int? = longOrNull(m, k)?.let {
        if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else throw ContractException("$k out of int range")
    }
    fun boolOrNull(m: Map<String, Any?>, k: String): Boolean? = m[k]?.let { it as? Boolean ?: throw ContractException("expected boolean $k") }

    @Suppress("UNCHECKED_CAST")
    fun mapOrNull(m: Map<String, Any?>, k: String): Map<String, Any?>? = m[k]?.let { it as? Map<String, Any?> ?: throw ContractException("expected object $k") }

    @Suppress("UNCHECKED_CAST")
    fun listOrNull(m: Map<String, Any?>, k: String): List<Any?>? = m[k]?.let { it as? List<Any?> ?: throw ContractException("expected array $k") }

    private fun w(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null") else sb.append(v)
            is String -> {
                sb.append('"')
                for (c in v) when {
                    c == '"' -> sb.append("\\\"")
                    c == '\\' -> sb.append("\\\\")
                    c == '\n' -> sb.append("\\n")
                    c == '\r' -> sb.append("\\r")
                    c == '\t' -> sb.append("\\t")
                    c < ' ' -> sb.append("\\u%04x".format(c.code))
                    else -> sb.append(c)
                }
                sb.append('"')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    w(sb, k.toString())
                    sb.append(':')
                    w(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    w(sb, x)
                }
                sb.append(']')
            }
            else -> throw ContractException("cannot encode ${v::class.java.simpleName}")
        }
    }

    private class P(val s: String) {
        var i = 0
        fun ws() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }
        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw ContractException("JSON too deep")
            ws()
            if (i >= s.length) throw ContractException("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> string()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw ContractException("unexpected '$c'")
            }
        }
        fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw ContractException("bad literal")
            i += word.length
            return v
        }
        fun obj(d: Int): Map<String, Any?> {
            i++
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') {
                i++
                return m
            }
            while (true) {
                ws()
                val k = string()
                ws()
                if (i >= s.length || s[i] != ':') throw ContractException("expected ':'")
                i++
                if (m.containsKey(k)) throw ContractException("duplicate $k")
                m[k] = value(d + 1)
                ws()
                if (i >= s.length) throw ContractException("unterminated object")
                if (s[i] == ',') {
                    i++
                    continue
                }
                if (s[i] == '}') {
                    i++
                    return m
                }
                throw ContractException("expected ',' or '}'")
            }
        }
        fun arr(d: Int): List<Any?> {
            i++
            val l = ArrayList<Any?>()
            ws()
            if (i < s.length && s[i] == ']') {
                i++
                return l
            }
            while (true) {
                l += value(d + 1)
                ws()
                if (i >= s.length) throw ContractException("unterminated array")
                if (s[i] == ',') {
                    i++
                    continue
                }
                if (s[i] == ']') {
                    i++
                    return l
                }
                throw ContractException("expected ',' or ']'")
            }
        }
        fun string(): String {
            if (s[i] != '"') throw ContractException("expected string")
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw ContractException("unterminated string")
                when (val c = s[i++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw ContractException("bad escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'u' -> {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> throw ContractException("bad escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun number(): Any {
            val m = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").matchAt(s, i) ?: throw ContractException("bad number")
            i += m.value.length
            return if (m.groups[2] == null && m.groups[3] == null) m.value.toLong() else m.value.toDouble()
        }
    }
}

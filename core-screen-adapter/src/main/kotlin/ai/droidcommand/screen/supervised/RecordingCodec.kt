package ai.droidcommand.screen.supervised

/**
 * Phone-only JSON for a [PhoneRecording]. No scripts, no tokens, no binary
 * screenshots — only paths. Version [VERSION] is the only accepted version.
 *
 * Import always starts the recording **off** ([PhoneRecording.enabled] false,
 * [PhoneRecording.imported] true) even if the file said otherwise.
 */
object RecordingCodec {
    const val FORMAT = "droidcommand.recording"
    const val VERSION = 1
    const val MAX_BYTES = 256 * 1024
    const val MAX_STEPS = SupervisedLimits.MAX_STEPS
    const val MAX_NAME_CHARS = 80
    const val MAX_GOAL_CHARS = SupervisedLimits.MAX_GOAL_CHARS
    const val MAX_REASON_CHARS = 400
    const val MAX_TEXT_CHARS = SupervisedLimits.MAX_TYPE_CHARS
    const val MAX_PATH_CHARS = 400

    private val TOP_FIELDS = setOf(
        "format", "version", "id", "name", "goal", "createdAtMs",
        "sourceRunId", "enabled", "imported", "steps",
    )
    private val STEP_FIELDS = setOf(
        "index", "kind", "reason", "target", "text", "direction",
        "packageName", "beforeThumb", "afterThumb", "expect",
    )
    private val EXPECT_FIELDS = setOf(
        "label", "text", "contentDescription", "resourceId", "packageName", "onMismatch",
    )
    private val TARGET_FIELDS = setOf(
        "label", "text", "contentDescription", "resourceId",
        "className", "packageName", "bounds",
    )
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    sealed class ParseResult {
        data class Ok(val recording: PhoneRecording) : ParseResult()
        data class Rejected(val reason: String) : ParseResult()
    }

    fun encode(recording: PhoneRecording): String {
        val steps = recording.steps.joinToString(",\n") { encodeStep(it).prependIndent("    ") }
        return buildString {
            appendLine("{")
            appendLine("  \"format\": ${quote(FORMAT)},")
            appendLine("  \"version\": $VERSION,")
            appendLine("  \"id\": ${quote(recording.id)},")
            appendLine("  \"name\": ${quote(recording.name)},")
            appendLine("  \"goal\": ${quote(recording.goal)},")
            appendLine("  \"createdAtMs\": ${recording.createdAtMs},")
            appendLine("  \"sourceRunId\": ${quote(recording.sourceRunId)},")
            appendLine("  \"enabled\": ${recording.enabled},")
            appendLine("  \"imported\": ${recording.imported},")
            appendLine("  \"steps\": [")
            if (steps.isNotBlank()) {
                appendLine(steps)
            }
            appendLine("  ]")
            append("}")
        }
    }

    /** Parse a file already on this phone. Honors enabled/imported as written. */
    fun parse(json: String): ParseResult = read(json, forImport = false)

    /** Parse a file the owner is bringing in. Always starts disabled. */
    fun parseForImport(json: String, newId: String): ParseResult = when (val parsed = read(json, forImport = true)) {
        is ParseResult.Rejected -> parsed
        is ParseResult.Ok -> ParseResult.Ok(
            parsed.recording.copy(id = newId, enabled = false, imported = true),
        )
    }

    private fun read(json: String, forImport: Boolean): ParseResult {
        if (json.length > MAX_BYTES) return ParseResult.Rejected("That file is too large.")
        val root = try {
            JsonMini.parse(json)
        } catch (e: Exception) {
            return ParseResult.Rejected("That is not valid JSON. ${e.message ?: ""}".trim())
        }
        if (root !is JsonMini.Obj) return ParseResult.Rejected("A recording must be a JSON object.")
        unknown(root, TOP_FIELDS, "recording")?.let { return ParseResult.Rejected(it) }
        val format = root.str("format") ?: return ParseResult.Rejected("Missing format.")
        if (format != FORMAT) return ParseResult.Rejected("This is not a DroidCommand recording.")
        val version = root.long("version") ?: return ParseResult.Rejected("Missing version.")
        if (version != VERSION.toLong()) {
            return ParseResult.Rejected("This recording uses version $version. This app reads version $VERSION only.")
        }
        val id = root.str("id").orEmpty().ifBlank { "rec-unknown" }
        val name = root.str("name").orEmpty().trim()
        if (name.isEmpty()) return ParseResult.Rejected("A recording needs a name.")
        if (name.length > MAX_NAME_CHARS) return ParseResult.Rejected("That name is too long.")
        if (name.contains('\n')) return ParseResult.Rejected("A name must be one line.")
        val goal = root.str("goal").orEmpty()
        if (goal.length > MAX_GOAL_CHARS) return ParseResult.Rejected("That goal is too long.")
        val createdAtMs = root.long("createdAtMs") ?: 0L
        val sourceRunId = root.str("sourceRunId").orEmpty()
        val enabled = if (forImport) false else root.bool("enabled") ?: false
        val imported = if (forImport) true else root.bool("imported") ?: false
        val stepsNode = root.fields["steps"] ?: return ParseResult.Rejected("A recording needs a steps list.")
        if (stepsNode !is JsonMini.Arr) return ParseResult.Rejected("steps must be a JSON array.")
        if (stepsNode.items.isEmpty()) return ParseResult.Rejected("A recording needs at least one step.")
        if (stepsNode.items.size > MAX_STEPS) return ParseResult.Rejected("A recording can have at most $MAX_STEPS steps.")
        val steps = mutableListOf<RecordedStep>()
        for ((i, item) in stepsNode.items.withIndex()) {
            if (item !is JsonMini.Obj) return ParseResult.Rejected("Step ${i + 1} is not an object.")
            when (val step = readStep(item, i + 1)) {
                is StepRead.Ok -> steps += step.step
                is StepRead.Rejected -> return ParseResult.Rejected(step.reason)
            }
        }
        return ParseResult.Ok(
            PhoneRecording(
                id = id,
                name = name,
                goal = goal,
                createdAtMs = createdAtMs,
                sourceRunId = sourceRunId,
                enabled = enabled,
                imported = imported,
                steps = steps,
                version = VERSION,
            ),
        )
    }

    private sealed class StepRead {
        data class Ok(val step: RecordedStep) : StepRead()
        data class Rejected(val reason: String) : StepRead()
    }

    private fun readStep(obj: JsonMini.Obj, fallbackIndex: Int): StepRead {
        unknown(obj, STEP_FIELDS, "step $fallbackIndex")?.let { return StepRead.Rejected(it) }
        val kind = RecordedKind.parse(obj.str("kind").orEmpty())
            ?: return StepRead.Rejected("Step $fallbackIndex has an unknown kind.")
        val reason = obj.str("reason").orEmpty().ifBlank { "No reason given." }
        if (reason.length > MAX_REASON_CHARS) return StepRead.Rejected("Step $fallbackIndex reason is too long.")
        val index = obj.long("index")?.toInt() ?: fallbackIndex
        val before = obj.str("beforeThumb").orEmpty()
        val after = obj.str("afterThumb").orEmpty()
        if (before.length > MAX_PATH_CHARS || after.length > MAX_PATH_CHARS) {
            return StepRead.Rejected("Step $index thumbnail path is too long.")
        }
        val expect: ExpectedResult? = if (obj.fields.containsKey("expect")) {
            val node = obj.fields["expect"]
            if (node is JsonMini.Null) {
                null
            } else if (node !is JsonMini.Obj) {
                return StepRead.Rejected("Step $index expect must be an object.")
            } else {
                when (val read = readExpect(node, index)) {
                    is ExpectRead.Rejected -> return StepRead.Rejected(read.reason)
                    is ExpectRead.Ok -> read.expect
                }
            }
        } else {
            null
        }
        return when (val built = readKind(obj, kind, index, reason, before, after)) {
            is StepRead.Rejected -> built
            is StepRead.Ok -> if (expect == null) built else StepRead.Ok(built.step.copy(expect = expect))
        }
    }

    private fun readKind(
        obj: JsonMini.Obj,
        kind: RecordedKind,
        index: Int,
        reason: String,
        before: String,
        after: String,
    ): StepRead {
        return when (kind) {
            RecordedKind.TAP -> {
                val targetNode = obj.fields["target"] as? JsonMini.Obj
                    ?: return StepRead.Rejected("Step $index tap needs a target element.")
                when (val target = readTarget(targetNode, index)) {
                    is TargetRead.Rejected -> StepRead.Rejected(target.reason)
                    is TargetRead.Ok -> {
                        if (!target.target.hasIdentity()) {
                            return StepRead.Rejected("Step $index tap has no label, resource-id, or text.")
                        }
                        StepRead.Ok(
                            RecordedStep(index, kind, reason, target = target.target, beforeThumb = before, afterThumb = after),
                        )
                    }
                }
            }
            RecordedKind.TYPE -> {
                val text = obj.str("text").orEmpty()
                if (text.length > MAX_TEXT_CHARS) return StepRead.Rejected("Step $index typed text is too long.")
                if (SecretRedaction.mustOmitText(text)) {
                    return StepRead.Rejected("Step $index looks like a password, code, or card number. It was not imported.")
                }
                StepRead.Ok(RecordedStep(index, kind, reason, text = text, beforeThumb = before, afterThumb = after))
            }
            RecordedKind.SCROLL -> {
                val raw = obj.str("direction").orEmpty().trim().lowercase()
                val direction = when (raw) {
                    "up" -> ScrollDirection.UP
                    "down" -> ScrollDirection.DOWN
                    "left" -> ScrollDirection.LEFT
                    "right" -> ScrollDirection.RIGHT
                    else -> return StepRead.Rejected("Step $index scroll needs direction up, down, left, or right.")
                }
                StepRead.Ok(RecordedStep(index, kind, reason, direction = direction, beforeThumb = before, afterThumb = after))
            }
            RecordedKind.BACK -> StepRead.Ok(RecordedStep(index, kind, reason, beforeThumb = before, afterThumb = after))
            RecordedKind.HOME -> StepRead.Ok(RecordedStep(index, kind, reason, beforeThumb = before, afterThumb = after))
            RecordedKind.OPEN_APP -> {
                val pkg = obj.str("packageName").orEmpty().trim()
                if (!PACKAGE.matches(pkg)) return StepRead.Rejected("Step $index open_app needs a valid package name.")
                if (ExcludedPackages.isExcluded(pkg)) {
                    return StepRead.Rejected("Step $index tries to open an excluded app.")
                }
                StepRead.Ok(RecordedStep(index, kind, reason, packageName = pkg, beforeThumb = before, afterThumb = after))
            }
        }
    }

    private sealed class ExpectRead {
        data class Ok(val expect: ExpectedResult) : ExpectRead()
        data class Rejected(val reason: String) : ExpectRead()
    }

    private fun readExpect(obj: JsonMini.Obj, index: Int): ExpectRead {
        unknown(obj, EXPECT_FIELDS, "step $index expect")?.let { return ExpectRead.Rejected(it) }
        for (key in listOf("label", "text", "contentDescription", "resourceId", "packageName", "onMismatch")) {
            val v = obj.fields[key] ?: continue
            if (v is JsonMini.Null) continue
            if (v !is JsonMini.Str) return ExpectRead.Rejected("Step $index expect $key must be text.")
        }
        val expect = ExpectedResult(
            label = obj.str("label").orEmpty().trim(),
            text = obj.str("text").orEmpty().trim(),
            contentDescription = obj.str("contentDescription").orEmpty().trim(),
            resourceId = obj.str("resourceId").orEmpty().trim(),
            packageName = obj.str("packageName").orEmpty().trim(),
            onMismatch = obj.str("onMismatch")?.trim()?.lowercase()?.ifBlank { ExpectedResult.STOP }
                ?: ExpectedResult.STOP,
        )
        if (!expect.hasCheck()) {
            return ExpectRead.Rejected(
                "Step $index expect needs at least one of label, text, contentDescription, resourceId, or packageName.",
            )
        }
        val longest = listOf(
            expect.label, expect.text, expect.contentDescription, expect.resourceId, expect.packageName,
        ).maxOf { it.length }
        if (longest > MAX_REASON_CHARS) return ExpectRead.Rejected("Step $index expect is too long.")
        if (expect.packageName.isNotBlank() && !PACKAGE.matches(expect.packageName)) {
            return ExpectRead.Rejected("Step $index expect packageName is not a valid package name.")
        }
        if (expect.onMismatch != ExpectedResult.STOP) {
            return ExpectRead.Rejected("Step $index expect onMismatch can only be stop. Replay always stops on a mismatch.")
        }
        val fields = listOf(expect.label, expect.text, expect.contentDescription, expect.resourceId)
        if (fields.any { SecretRedaction.mustOmitText(it) || SecretRedaction.containsSensitiveShape(it) }) {
            return ExpectRead.Rejected(
                "Step $index expect looks like a password, code, or card number. It was not saved.",
            )
        }
        return ExpectRead.Ok(expect)
    }

    private sealed class TargetRead {
        data class Ok(val target: RecordedTarget) : TargetRead()
        data class Rejected(val reason: String) : TargetRead()
    }

    private fun readTarget(obj: JsonMini.Obj, index: Int): TargetRead {
        unknown(obj, TARGET_FIELDS, "step $index target")?.let { return TargetRead.Rejected(it) }
        return TargetRead.Ok(
            RecordedTarget(
                label = obj.str("label").orEmpty(),
                text = obj.str("text").orEmpty(),
                contentDescription = obj.str("contentDescription").orEmpty(),
                resourceId = obj.str("resourceId").orEmpty(),
                className = obj.str("className").orEmpty(),
                packageName = obj.str("packageName").orEmpty(),
                bounds = obj.str("bounds").orEmpty(),
            ),
        )
    }

    private fun encodeStep(step: RecordedStep): String = buildString {
        appendLine("{")
        appendLine("  \"index\": ${step.index},")
        appendLine("  \"kind\": ${quote(step.kind.wire())},")
        appendLine("  \"reason\": ${quote(step.reason)},")
        when (step.kind) {
            RecordedKind.TAP -> {
                val t = step.target
                if (t != null) {
                    appendLine("  \"target\": {")
                    appendLine("    \"label\": ${quote(t.label)},")
                    appendLine("    \"text\": ${quote(t.text)},")
                    appendLine("    \"contentDescription\": ${quote(t.contentDescription)},")
                    appendLine("    \"resourceId\": ${quote(t.resourceId)},")
                    appendLine("    \"className\": ${quote(t.className)},")
                    appendLine("    \"packageName\": ${quote(t.packageName)},")
                    appendLine("    \"bounds\": ${quote(t.bounds)}")
                    appendLine("  },")
                }
            }
            RecordedKind.TYPE -> appendLine("  \"text\": ${quote(step.text.orEmpty())},")
            RecordedKind.SCROLL -> appendLine("  \"direction\": ${quote(step.direction?.name?.lowercase().orEmpty())},")
            RecordedKind.OPEN_APP -> appendLine("  \"packageName\": ${quote(step.packageName.orEmpty())},")
            RecordedKind.BACK, RecordedKind.HOME -> Unit
        }
        appendLine("  \"beforeThumb\": ${quote(step.beforeThumb)},")
        val e = step.expect
        if (e == null) {
            append("  \"afterThumb\": ${quote(step.afterThumb)}")
        } else {
            appendLine("  \"afterThumb\": ${quote(step.afterThumb)},")
            appendLine("  \"expect\": {")
            appendLine("    \"label\": ${quote(e.label)},")
            appendLine("    \"text\": ${quote(e.text)},")
            appendLine("    \"contentDescription\": ${quote(e.contentDescription)},")
            appendLine("    \"resourceId\": ${quote(e.resourceId)},")
            appendLine("    \"packageName\": ${quote(e.packageName)},")
            appendLine("    \"onMismatch\": ${quote(ExpectedResult.STOP)}")
            append("  }")
        }
        appendLine()
        append("}")
    }

    private fun unknown(obj: JsonMini.Obj, allowed: Set<String>, where: String): String? {
        val extra = obj.fields.keys.filter { it !in allowed }
        if (extra.isEmpty()) return null
        return "Unknown field '${extra.first()}' on $where."
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
        append('"')
    }
}

/** Small JSON tree for recordings. Not a general JSON library. */
internal object JsonMini {
    sealed class Value
    data class Obj(val fields: Map<String, Value>) : Value() {
        fun str(key: String): String? = (fields[key] as? Str)?.value
        fun long(key: String): Long? = when (val v = fields[key]) {
            is Num -> v.value
            is Str -> v.value.toLongOrNull()
            else -> null
        }
        fun bool(key: String): Boolean? = when (val v = fields[key]) {
            is Bool -> v.value
            is Str -> v.value.equals("true", ignoreCase = true)
            else -> null
        }
    }
    data class Arr(val items: List<Value>) : Value()
    data class Str(val value: String) : Value()
    data class Num(val value: Long) : Value()
    data class Bool(val value: Boolean) : Value()
    object Null : Value()

    fun parse(raw: String): Value {
        val p = Parser(raw)
        val value = p.parseValue()
        p.skipWs()
        if (!p.done()) error("Unexpected trailing text.")
        return value
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun done(): Boolean = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun parseValue(): Value {
            skipWs()
            if (i >= s.length) error("Unexpected end of JSON.")
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> Str(parseString())
                't' -> parseLiteral("true", Bool(true))
                'f' -> parseLiteral("false", Bool(false))
                'n' -> parseLiteral("null", Null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected '${s[i]}'.")
            }
        }

        private fun parseObject(): Obj {
            expect('{')
            val fields = linkedMapOf<String, Value>()
            skipWs()
            if (peek('}')) {
                i++
                return Obj(fields)
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                fields[key] = parseValue()
                skipWs()
                when {
                    peek(',') -> {
                        i++
                        skipWs()
                        if (peek('}')) error("Trailing comma.")
                    }
                    peek('}') -> {
                        i++
                        return Obj(fields)
                    }
                    else -> error("Expected comma or closing brace.")
                }
            }
        }

        private fun parseArray(): Arr {
            expect('[')
            val items = mutableListOf<Value>()
            skipWs()
            if (peek(']')) {
                i++
                return Arr(items)
            }
            while (true) {
                items += parseValue()
                skipWs()
                when {
                    peek(',') -> {
                        i++
                        skipWs()
                        if (peek(']')) error("Trailing comma.")
                    }
                    peek(']') -> {
                        i++
                        return Arr(items)
                    }
                    else -> error("Expected comma or closing bracket.")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (i < s.length) {
                when (val c = s[i++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (i >= s.length) error("Bad escape.")
                        when (val n = s[i++]) {
                            '"', '\\', '/' -> out.append(n)
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) error("Bad unicode escape.")
                                val hex = s.substring(i, i + 4)
                                out.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> error("Bad escape.")
                        }
                    }
                    else -> out.append(c)
                }
            }
            error("Unclosed string.")
        }

        private fun parseNumber(): Num {
            val start = i
            if (peek('-')) i++
            if (i >= s.length || s[i] !in '0'..'9') error("Bad number.")
            while (i < s.length && s[i] in '0'..'9') i++
            if (peek('.')) {
                i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val raw = s.substring(start, i)
            val asLong = raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
                ?: error("Bad number.")
            return Num(asLong)
        }

        private fun parseLiteral(word: String, value: Value): Value {
            if (s.regionMatches(i, word, 0, word.length)) {
                i += word.length
                return value
            }
            error("Expected $word.")
        }

        private fun expect(c: Char) {
            skipWs()
            if (i >= s.length || s[i] != c) error("Expected '$c'.")
            i++
        }

        private fun peek(c: Char): Boolean = i < s.length && s[i] == c
    }
}

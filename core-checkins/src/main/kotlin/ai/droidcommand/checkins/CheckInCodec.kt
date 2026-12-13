package ai.droidcommand.checkins

internal object CheckInCodec {
    private const val RECORD = "%%"

    fun encodeCheckIns(items: List<CheckIn>): String = items.joinToString("\n$RECORD\n") { encodeOne(it) }

    fun decodeCheckIns(text: String): List<CheckIn> =
        split(text).mapNotNull { decodeOne(it) }

    fun encodeNotes(items: List<CheckInNote>): String = items.joinToString("\n$RECORD\n") { encodeNote(it) }

    fun decodeNotes(text: String): List<CheckInNote> =
        split(text).mapNotNull { decodeNote(it) }

    private fun encodeOne(item: CheckIn): String = buildString {
        line("id", item.id)
        line("prompt", item.prompt)
        line("paused", item.paused.toString())
        line("created", item.createdAtMillis.toString())
        when (val schedule = item.schedule) {
            is CheckInSchedule.DailyAt -> {
                line("kind", "daily")
                line("hour", schedule.hour.toString())
                line("minute", schedule.minute.toString())
            }
            is CheckInSchedule.EveryHours -> {
                line("kind", "every_hours")
                line("hours", schedule.hours.toString())
            }
        }
    }.trimEnd()

    private fun decodeOne(block: String): CheckIn? {
        val map = fields(block)
        val id = map["id"] ?: return null
        val prompt = map["prompt"] ?: return null
        val created = map["created"]?.toLongOrNull() ?: return null
        val schedule = when (map["kind"]) {
            "daily" -> CheckInSchedule.DailyAt(map["hour"]?.toIntOrNull() ?: return null, map["minute"]?.toIntOrNull() ?: 0)
            "every_hours" -> CheckInSchedule.EveryHours(map["hours"]?.toIntOrNull() ?: return null)
            else -> return null
        }
        val draft = CheckInValidator.validate(
            CheckIn(id, prompt, schedule, map["paused"].equals("true", ignoreCase = true), created),
        )
        return (draft as? CheckInDraft.Ok)?.checkIn
    }

    private fun encodeNote(note: CheckInNote): String = buildString {
        line("id", note.id)
        line("checkInId", note.checkInId)
        line("prompt", note.prompt)
        line("at", note.atMillis.toString())
        line("ok", note.ok.toString())
        line("text", note.text)
        if (note.notice != null) line("notice", note.notice)
    }.trimEnd()

    private fun decodeNote(block: String): CheckInNote? {
        val map = fields(block)
        val id = map["id"] ?: return null
        val checkInId = map["checkInId"] ?: return null
        val prompt = map["prompt"] ?: return null
        val at = map["at"]?.toLongOrNull() ?: return null
        val text = map["text"] ?: return null
        return CheckInNote(id, checkInId, prompt, at, map["ok"].equals("true", ignoreCase = true), text, map["notice"])
    }

    private fun StringBuilder.line(key: String, value: String) {
        append(key).append('=').append(escape(value)).append('\n')
    }

    private fun split(text: String): List<String> =
        text.split("\n$RECORD\n").map { block ->
            block.lineSequence()
                .filter { line ->
                    val trimmed = line.trim()
                    trimmed.isNotEmpty() && !trimmed.startsWith("#")
                }
                .joinToString("\n")
        }.filter { it.isNotBlank() }

    private fun fields(block: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        for (raw in block.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            map[line.substring(0, eq)] = unescape(line.substring(eq + 1))
        }
        return map
    }

    private fun escape(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> Unit
                else -> append(ch)
            }
        }
    }

    private fun unescape(value: String): String = buildString(value.length) {
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(value[i + 1])
                }
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }
}

package ai.droidcommand.triggers

internal object TriggerCodec {
    private const val RECORD = "%%"

    fun encode(items: List<TriggerRule>): String = items.joinToString("\n$RECORD\n") { encodeOne(it) }

    fun decode(text: String): List<TriggerRule> = split(text).mapNotNull { decodeOne(it) }.take(TriggerLimits.MAX_RULES)

    private fun encodeOne(rule: TriggerRule): String = buildString {
        line("id", rule.id)
        line("name", rule.name)
        line("paused", rule.paused.toString())
        line("created", rule.createdAtMillis.toString())
        when (val c = rule.condition) {
            is TriggerCondition.NotificationFrom -> {
                line("when", "notification")
                line("package", c.packageName)
                line("contains", c.contains)
            }
            is TriggerCondition.PowerChange -> {
                line("when", "power")
                line("connected", c.connected.toString())
            }
        }
        when (val a = rule.action) {
            is TriggerAction.QuickCommand -> {
                line("do", "quick")
                line("action", a.actionId)
                line("noAsk", a.runWithoutAsking.toString())
            }
            TriggerAction.SpeakNotification -> line("do", "speak")
            is TriggerAction.OfferPhoneTask -> {
                line("do", "phone_task")
                line("goal", a.goal)
            }
        }
    }.trimEnd()

    private fun decodeOne(block: String): TriggerRule? {
        val map = fields(block)
        val id = map["id"] ?: return null
        val name = map["name"] ?: return null
        val created = map["created"]?.toLongOrNull() ?: return null
        val condition = when (map["when"]) {
            "notification" -> TriggerCondition.NotificationFrom(map["package"] ?: return null, map["contains"].orEmpty())
            "power" -> TriggerCondition.PowerChange(map["connected"].equals("true", ignoreCase = true))
            else -> return null
        }
        val action = when (map["do"]) {
            "quick" -> TriggerAction.QuickCommand(map["action"] ?: return null, map["noAsk"].equals("true", ignoreCase = true))
            "speak" -> TriggerAction.SpeakNotification
            "phone_task" -> TriggerAction.OfferPhoneTask(map["goal"] ?: return null)
            else -> return null
        }
        val rule = TriggerRule(id, name, condition, action, map["paused"].equals("true", ignoreCase = true), created)
        return (TriggerValidator.validate(rule) as? TriggerDraft.Ok)?.rule
    }

    private fun StringBuilder.line(key: String, value: String) {
        append(key).append('=').append(escape(value)).append('\n')
    }

    private fun split(text: String): List<String> =
        text.split("\n$RECORD\n").map { block ->
            block.lineSequence().filter {
                val t = it.trim()
                t.isNotEmpty() && !t.startsWith("#")
            }.joinToString("\n")
        }.filter { it.isNotBlank() }

    private fun fields(block: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        for (raw in block.lineSequence()) {
            val line = raw.trim()
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            map[line.substring(0, eq)] = unescape(line.substring(eq + 1))
        }
        return map
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n")

    private fun unescape(value: String): String = buildString(value.length) {
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                append(if (value[i + 1] == 'n') '\n' else value[i + 1])
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }
}

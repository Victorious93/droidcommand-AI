package ai.droidcommand.generatedui

/**
 * Pulls at most one `answer-card` fenced JSON object out of untrusted model text.
 * Malformed, oversized, or extra-keyed cards are [AnswerCardParse.Rejected] so the
 * caller can fall back to plain text. Nothing here runs a tool or follows a URL.
 */
sealed class AnswerCardParse {
    data object Absent : AnswerCardParse()

    data class Found(
        val card: AnswerCard,
        val surroundingText: String,
    ) : AnswerCardParse()

    data class Rejected(
        val reason: String,
    ) : AnswerCardParse()
}

object AnswerCardParser {
    private val OPEN = Regex("(?:^|\\n)```" + AnswerCardLimits.FENCE_LANGUAGE + "[ \\t]*\\n")
    private val CLOSE = Regex("\\n```[ \\t]*(?=\\n|$)")
    private val URLISH = Regex("(?i)(https?://|intent:|market:|geo:|file:|content:|javascript:|data:|www\\.)")
    private val ROOT_KEYS = setOf("type", "prompt", "options", "fields")
    private val OPTION_KEYS = setOf("id", "label")
    private val FIELD_KEYS = setOf("id", "label", "hint")

    fun parseMessage(text: String): AnswerCardParse {
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        val fences = findFences(normalized)
        if (fences.isEmpty()) return AnswerCardParse.Absent
        if (fences.size > AnswerCardLimits.MAX_FENCES) return AnswerCardParse.Rejected("more than one card")
        val fence = fences.single()
        if (fence.json.length > AnswerCardLimits.MAX_JSON_CHARS) return AnswerCardParse.Rejected("card too large")
        val json = try {
            StrictJson.parse(fence.json)
        } catch (_: JsonReadException) {
            return AnswerCardParse.Rejected("malformed JSON")
        }
        val card = parseCard(json) ?: return AnswerCardParse.Rejected("rejected schema")
        val surrounding = (normalized.substring(0, fence.start) + normalized.substring(fence.end)).trim()
        return AnswerCardParse.Found(card, surrounding)
    }

    private data class Fence(val json: String, val start: Int, val end: Int)

    private fun findFences(text: String): List<Fence> {
        val found = mutableListOf<Fence>()
        var from = 0
        while (from < text.length) {
            val open = OPEN.find(text, from) ?: break
            val contentStart = open.range.last + 1
            val close = CLOSE.find(text, contentStart - 1) ?: return found + Fence("", open.range.first, text.length)
            val json = text.substring(contentStart, close.range.first)
            found += Fence(json.trim(), open.range.first, close.range.last + 1)
            from = close.range.last + 1
            if (found.size > AnswerCardLimits.MAX_FENCES) return found
        }
        return found
    }

    private fun parseCard(value: JsonVal): AnswerCard? {
        val obj = value as? JsonVal.Obj ?: return null
        if (obj.entries.keys.any { it !in ROOT_KEYS }) return null
        val type = string(obj, "type") ?: return null
        val prompt = string(obj, "prompt") ?: return null
        if (!usableText(prompt, AnswerCardLimits.MAX_PROMPT_CHARS)) return null
        return when (type) {
            "choice" -> {
                if ("fields" in obj.entries) return null
                val options = options(obj.entries["options"] ?: return null) ?: return null
                AnswerCard.Choice(prompt, options)
            }
            "yesno" -> {
                if ("options" in obj.entries || "fields" in obj.entries) return null
                AnswerCard.YesNo(prompt)
            }
            "form" -> {
                if ("options" in obj.entries) return null
                val fields = fields(obj.entries["fields"] ?: return null) ?: return null
                AnswerCard.Form(prompt, fields)
            }
            else -> null
        }
    }

    private fun options(value: JsonVal): List<AnswerOption>? {
        val arr = value as? JsonVal.Arr ?: return null
        if (arr.items.isEmpty() || arr.items.size > AnswerCardLimits.MAX_OPTIONS) return null
        val out = ArrayList<AnswerOption>(arr.items.size)
        val seen = HashSet<String>()
        for (item in arr.items) {
            val obj = item as? JsonVal.Obj ?: return null
            if (obj.entries.keys.any { it !in OPTION_KEYS }) return null
            val id = string(obj, "id") ?: return null
            val label = string(obj, "label") ?: return null
            if (!AnswerCardLimits.ID_PATTERN.matches(id)) return null
            if (!usableText(label, AnswerCardLimits.MAX_LABEL_CHARS)) return null
            if (!seen.add(id)) return null
            out += AnswerOption(id, label)
        }
        return out
    }

    private fun fields(value: JsonVal): List<AnswerField>? {
        val arr = value as? JsonVal.Arr ?: return null
        if (arr.items.isEmpty() || arr.items.size > AnswerCardLimits.MAX_FIELDS) return null
        val out = ArrayList<AnswerField>(arr.items.size)
        val seen = HashSet<String>()
        for (item in arr.items) {
            val obj = item as? JsonVal.Obj ?: return null
            if (obj.entries.keys.any { it !in FIELD_KEYS }) return null
            val id = string(obj, "id") ?: return null
            val label = string(obj, "label") ?: return null
            if (!AnswerCardLimits.ID_PATTERN.matches(id)) return null
            if (!usableText(label, AnswerCardLimits.MAX_LABEL_CHARS)) return null
            val hint = if ("hint" in obj.entries) {
                val h = string(obj, "hint") ?: return null
                if (!usableText(h, AnswerCardLimits.MAX_HINT_CHARS)) return null
                h
            } else {
                null
            }
            if (!seen.add(id)) return null
            out += AnswerField(id, label, hint)
        }
        return out
    }

    private fun string(obj: JsonVal.Obj, key: String): String? {
        val value = obj.entries[key] as? JsonVal.Str ?: return null
        return value.value.trim().takeIf { it.isNotEmpty() }
    }

    private fun usableText(text: String, maxChars: Int): Boolean {
        if (text.length > maxChars) return false
        if (text.startsWith("/")) return false
        if (URLISH.containsMatchIn(text)) return false
        if (text.any { it.isISOControl() }) return false
        return true
    }
}

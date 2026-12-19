package ai.droidcommand.screen.supervised

/**
 * Turns a model reply into exactly one [PhoneAction]. Extra actions, unknown
 * verbs, and free-form prose without a JSON object are rejected.
 */
object StepPlanner {
    private val OBJECT = Regex("""\{[^{}]*\}""", RegexOption.DOT_MATCHES_ALL)
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    fun parse(raw: String, observation: ScreenObservation): PlanResult {
        val objects = OBJECT.findAll(raw).map { it.value }.toList()
        if (objects.isEmpty()) return PlanResult.Invalid("The reply had no JSON step.")
        if (objects.size > 1) return PlanResult.Invalid("Only one step at a time is allowed.")
        val fields = fields(objects.first()) ?: return PlanResult.Invalid("The JSON step could not be read.")
        return fromFields(fields, observation)
    }

    /**
     * The same rules as [parse] for a step whose fields are already separated, such as an MCP tool call's
     * arguments (ai.droidcommand.screen.agentbridge). Values are the plain strings; numbers as their text.
     */
    fun fromFields(fields: Map<String, String>, observation: ScreenObservation): PlanResult {
        val action = (fields["action"] ?: fields["type"] ?: "").trim().lowercase()
        val reason = (fields["reason"] ?: fields["thought"] ?: "").trim().ifBlank { "No reason given." }
        return when (action) {
            "tap", "click", "long_press" -> tap(fields, observation, reason, longPress = action == "long_press")
            "wait_for_element" -> {
                val label = fields["text"].orEmpty().trim()
                if (!PhoneAction.WaitForElement.valid(label)) return PlanResult.Invalid("Wait needs a short, non-sensitive label.")
                PlanResult.Ok(PhoneAction.WaitForElement(label, reason))
            }
            "type", "input", "enter_text" -> type(fields, reason)
            "scroll" -> scroll(fields, reason)
            "swipe" -> {
                val direction = ScrollDirection.entries.firstOrNull { it.name.equals(fields["direction"], ignoreCase = true) }
                    ?: return PlanResult.Invalid("Swipe needs a direction.")
                val percent = fields["percent"]?.toIntOrNull() ?: return PlanResult.Invalid("Swipe needs a distance from 10 to 70 percent.")
                if (percent !in 10..70) return PlanResult.Invalid("Swipe distance must be 10 to 70 percent.")
                PlanResult.Ok(PhoneAction.Swipe(direction, percent, reason))
            }
            "back" -> PlanResult.Ok(PhoneAction.Back(reason))
            "home" -> PlanResult.Ok(PhoneAction.Home(reason))
            "open_app", "launch", "open" -> openApp(fields, reason)
            "done", "finish", "complete" -> PlanResult.Ok(PhoneAction.Done(reason))
            "hand_back", "handoff", "stop", "human" -> PlanResult.Ok(PhoneAction.HandBack(reason))
            "" -> PlanResult.Invalid("The JSON step named no action.")
            else -> PlanResult.Invalid("Unknown action '$action'.")
        }
    }

    fun prompt(goal: String, observation: ScreenObservation, stepsTaken: Int, maxSteps: Int): String = buildString {
        appendLine("You are helping the phone's owner do ONE on-screen step.")
        appendLine("Goal: ${goal.trim()}")
        appendLine("Steps so far: $stepsTaken of $maxSteps.")
        appendLine("Reply with a single JSON object and nothing else.")
        appendLine("""Allowed: {"action":"tap","element":N,"reason":"..."}""")
        appendLine("""{"action":"long_press","element":N,"reason":"..."}""")
        appendLine("""{"action":"swipe","direction":"down|up|left|right","percent":40,"reason":"..."} finger direction, 10 to 70 percent""")
        appendLine("""{"action":"wait_for_element","text":"exact visible label","reason":"..."} up to 5 seconds""")
        appendLine("""{"action":"type","text":"...","reason":"..."}""")
        appendLine("""{"action":"scroll","direction":"down|up|left|right","reason":"..."}""")
        appendLine("""{"action":"back","reason":"..."}""")
        appendLine("""{"action":"home","reason":"..."}""")
        appendLine("""{"action":"open_app","package":"com.example.app","reason":"..."}""")
        appendLine("""{"action":"done","reason":"..."} if the goal is finished.""")
        appendLine("""{"action":"hand_back","reason":"..."} for login, password, OTP, captcha, payment, permissions, or system settings.""")
        appendLine("Never tap Approve, Allow once, Send, Pay, Buy, Delete, Uninstall, or Install.")
        appendLine("Never type passwords or card numbers.")
        appendLine("Never control DroidCommand's own cards or VictoryPed, VictorLink64, MatchVictorious, VictorOps Zombies.")
        appendLine()
        append(observation.labelledForModel())
    }

    private fun tap(fields: Map<String, String>, observation: ScreenObservation, reason: String, longPress: Boolean): PlanResult {
        val id = fields["element"]?.toIntOrNull()
            ?: fields["element_id"]?.toIntOrNull()
            ?: fields["id"]?.toIntOrNull()
            ?: return PlanResult.Invalid("A tap needs an element number.")
        val el = observation.element(id) ?: return PlanResult.Invalid("Element #$id is not on this screen.")
        return PlanResult.Ok(PhoneAction.Tap(id, el.centerX, el.centerY, reason, longPress))
    }

    private fun type(fields: Map<String, String>, reason: String): PlanResult {
        val text = fields["text"] ?: fields["value"] ?: return PlanResult.Invalid("A type step needs text.")
        if (text.length > SupervisedLimits.MAX_TYPE_CHARS) {
            return PlanResult.Invalid("Typed text is too long (max ${SupervisedLimits.MAX_TYPE_CHARS} characters).")
        }
        if (HandBackDetector.looksLikeSecret(text)) {
            return PlanResult.Invalid("Refusing to type a password or card number.")
        }
        return PlanResult.Ok(PhoneAction.Type(text, reason))
    }

    private fun scroll(fields: Map<String, String>, reason: String): PlanResult {
        val raw = (fields["direction"] ?: fields["dir"] ?: "down").trim().lowercase()
        val direction = when (raw) {
            "up" -> ScrollDirection.UP
            "down" -> ScrollDirection.DOWN
            "left" -> ScrollDirection.LEFT
            "right" -> ScrollDirection.RIGHT
            else -> return PlanResult.Invalid("Scroll direction must be up, down, left, or right.")
        }
        return PlanResult.Ok(PhoneAction.Scroll(direction, reason))
    }

    private fun openApp(fields: Map<String, String>, reason: String): PlanResult {
        val pkg = (fields["package"] ?: fields["packageName"] ?: fields["app"] ?: "").trim()
        if (!PACKAGE.matches(pkg)) return PlanResult.Invalid("open_app needs a valid Android package name.")
        if (ExcludedPackages.isExcluded(pkg)) return PlanResult.Invalid("Refusing to open an excluded app.")
        return PlanResult.Ok(PhoneAction.OpenApp(pkg, reason))
    }

    private fun fields(json: String): Map<String, String>? {
        val body = json.trim().removePrefix("{").removeSuffix("}")
        if (body.isBlank()) return emptyMap()
        val map = linkedMapOf<String, String>()
        var i = 0
        while (i < body.length) {
            while (i < body.length && (body[i] == ',' || body[i].isWhitespace())) i++
            if (i >= body.length) break
            if (body[i] != '"') return null
            val keyEnd = body.indexOf('"', i + 1)
            if (keyEnd < 0) return null
            val key = body.substring(i + 1, keyEnd)
            i = keyEnd + 1
            while (i < body.length && body[i].isWhitespace()) i++
            if (i >= body.length || body[i] != ':') return null
            i++
            while (i < body.length && body[i].isWhitespace()) i++
            if (i >= body.length) return null
            val value: String
            if (body[i] == '"') {
                val parsed = readString(body, i + 1) ?: return null
                value = parsed.first
                i = parsed.second
            } else {
                val start = i
                while (i < body.length && body[i] != ',' && body[i] != '}') i++
                value = body.substring(start, i).trim()
            }
            if (key in map) return null
            map[key] = value
        }
        return map
    }

    private fun readString(body: String, from: Int): Pair<String, Int>? {
        val out = StringBuilder()
        var i = from
        while (i < body.length) {
            when (val c = body[i]) {
                '"' -> return out.toString() to (i + 1)
                '\\' -> {
                    if (i + 1 >= body.length) return null
                    when (val n = body[i + 1]) {
                        '"', '\\', '/' -> out.append(n)
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        else -> out.append(n)
                    }
                    i += 2
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return null
    }
}

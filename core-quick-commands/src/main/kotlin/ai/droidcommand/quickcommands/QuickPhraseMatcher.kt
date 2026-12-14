package ai.droidcommand.quickcommands

/**
 * Layer 1: deterministic phrase patterns for [QuickActions]. A near-miss must not match.
 */
object QuickPhraseMatcher {
    private val leadingFiller = Regex("^(please |can you |could you |would you |will you |hey |ok |okay |just |go ahead and )+")
    private val trailingFiller = Regex("( please| now| thanks| thank you| for me| on this phone| on my phone)+$")
    private val fillers = setOf("the", "a", "an", "my", "this", "phone", "phones", "please", "now", "just")

    private val forbidden = listOf(
        "wifi", "wi-fi", "wi fi", "bluetooth", "airplane",
        "text", "sms", "message", "email", "call", "dial", "ring",
        "pay", "purchase", "buy", "send money", "transfer money",
        "password", "pin", "passcode",
        "delete", "wipe", "format", "root", "flash the",
        "brightness", "location", "gps",
    )

    fun match(raw: String): QuickMatch? {
        val normalized = normalize(raw)
        if (normalized.isBlank() || normalized.length > 200) return null
        if (refusesNormalized(normalized)) return null

        alarm(normalized, raw)?.let { return it }

        val compact = stripFillers(normalized)
        return when {
            flashlightOn(compact) -> QuickMatch(QuickActions.FLASHLIGHT_ON, source = QuickMatchSource.RULES, phrase = raw)
            flashlightOff(compact) -> QuickMatch(QuickActions.FLASHLIGHT_OFF, source = QuickMatchSource.RULES, phrase = raw)
            battery(compact) -> QuickMatch(QuickActions.BATTERY_STATUS, source = QuickMatchSource.RULES, phrase = raw)
            volumeUp(compact) -> QuickMatch(QuickActions.VOLUME_UP, source = QuickMatchSource.RULES, phrase = raw)
            volumeDown(compact) -> QuickMatch(QuickActions.VOLUME_DOWN, source = QuickMatchSource.RULES, phrase = raw)
            volumeMute(compact) -> QuickMatch(QuickActions.VOLUME_MUTE, source = QuickMatchSource.RULES, phrase = raw)
            openCamera(compact) -> QuickMatch(QuickActions.OPEN_CAMERA, source = QuickMatchSource.RULES, phrase = raw)
            openClock(compact) -> QuickMatch(QuickActions.OPEN_CLOCK, source = QuickMatchSource.RULES, phrase = raw)
            openCalculator(compact) -> QuickMatch(QuickActions.OPEN_CALCULATOR, source = QuickMatchSource.RULES, phrase = raw)
            dndOn(compact) -> QuickMatch(QuickActions.DND_ON, source = QuickMatchSource.RULES, phrase = raw)
            dndOff(compact) -> QuickMatch(QuickActions.DND_OFF, source = QuickMatchSource.RULES, phrase = raw)
            else -> null
        }
    }

    fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("[’']"), "")
            .replace(Regex("[.!?,\"]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    internal fun stripFillers(normalized: String): String =
        normalized.replace(leadingFiller, "").replace(trailingFiller, "").trim()

    private fun flashlightOn(s: String): Boolean =
        s.matches(Regex("(turn|switch|put) (on )?(the )?(flashlight|torch|flash light)")) ||
            s.matches(Regex("(turn|switch|put) (the )?(flashlight|torch|flash light) on")) ||
            s.matches(Regex("(enable|activate) (the )?(flashlight|torch)")) ||
            s == "flashlight on" || s == "torch on" || s == "light on"

    private fun flashlightOff(s: String): Boolean =
        s.matches(Regex("(turn|switch|put) (off )?(the )?(flashlight|torch|flash light)")) ||
            s.matches(Regex("(turn|switch|put) (the )?(flashlight|torch|flash light) off")) ||
            s.matches(Regex("(disable|deactivate) (the )?(flashlight|torch)")) ||
            s == "flashlight off" || s == "torch off" || s == "light off"

    private fun battery(s: String): Boolean =
        s.matches(Regex("(what is|whats|how is|hows|check|show|tell me) (my |the )?(battery)( level| percent| percentage| status)?")) ||
            s.matches(Regex("(battery)( level| percent| percentage| status)?")) ||
            s == "how much battery" || s == "battery left"

    private fun volumeUp(s: String): Boolean =
        s.matches(Regex("(turn |turn the |raise |increase |crank )?volume up")) ||
            s.matches(Regex("(turn|crank) up (the )?volume")) ||
            s == "louder" || s == "volume louder" || s == "media volume up"

    private fun volumeDown(s: String): Boolean =
        s.matches(Regex("(turn |turn the |lower |decrease )?volume down")) ||
            s.matches(Regex("(turn|put) down (the )?volume")) ||
            s == "quieter" || s == "volume quieter" || s == "media volume down"

    private fun volumeMute(s: String): Boolean =
        s.matches(Regex("mute (the )?(volume|sound|media|phone)?")) ||
            s == "mute" || s == "silence media"

    private fun openCamera(s: String): Boolean =
        s.matches(Regex("(open|launch|start|show) (the |my )?(camera)( app)?")) ||
            s == "camera"

    private fun openClock(s: String): Boolean =
        s.matches(Regex("(open|launch|show) (the |my )?(clock|alarms|alarm clock)( app)?"))

    private fun openCalculator(s: String): Boolean =
        s.matches(Regex("(open|launch|show) (the |my )?(calculator|calc)( app)?"))

    private fun dndOn(s: String): Boolean =
        s.matches(Regex("(turn|switch) on (do not disturb|dont disturb|dnd)")) ||
            s.matches(Regex("(enable|activate) (do not disturb|dnd)")) ||
            s.matches(Regex("(do not disturb|dnd) on")) ||
            s == "do not disturb" || s == "dnd"

    private fun dndOff(s: String): Boolean =
        s.matches(Regex("(turn|switch) off (do not disturb|dont disturb|dnd)")) ||
            s.matches(Regex("(disable|deactivate) (do not disturb|dnd)")) ||
            s.matches(Regex("(do not disturb|dnd) off"))

    private fun alarm(normalized: String, raw: String): QuickMatch? {
        val s = stripFillers(normalized)
        val m = Regex("^(set )?(an |a )?(alarm )(for |at )(.+)$").find(s)
            ?: Regex("^wake me (up )?(at |for )?(.+)$").find(s)
            ?: return null
        val timeText = m.groupValues.last().trim()
        val parsed = parseTime(timeText) ?: return null
        return QuickMatch(
            QuickActions.SET_ALARM,
            arguments = mapOf("hour" to parsed.first.toString(), "minute" to parsed.second.toString()),
            source = QuickMatchSource.RULES,
            phrase = raw,
        )
    }

    internal fun parseTime(text: String): Pair<Int, Int>? {
        val t = text.trim().replace("o clock", "oclock").replace("o'clock", "oclock")
        val am = t.endsWith("am") || t.endsWith("a m") || t.endsWith("a.m")
        val pm = t.endsWith("pm") || t.endsWith("p m") || t.endsWith("p.m")
        val core = t.replace(Regex("(a\\.m\\.?|p\\.m\\.?|am|pm|a m|p m|oclock)$"), "").trim()
        val hm = Regex("^(\\d{1,2})(?::(\\d{2}))?$").find(core) ?: return null
        var hour = hm.groupValues[1].toInt()
        val minute = hm.groupValues[2].ifBlank { "0" }.toInt()
        if (minute !in 0..59) return null
        if (am || pm) {
            if (hour !in 1..12) return null
            if (am && hour == 12) hour = 0
            if (pm && hour != 12) hour += 12
        } else if (hour !in 0..23) {
            return null
        }
        return hour to minute
    }

    /** Exposed for tests: leftover tokens after stripping known fillers. */
    fun leftoverTokens(normalized: String): List<String> =
        stripFillers(normalized).split(" ").filter { it.isNotBlank() && it !in fillers }

    /** True when the phrase names something this feature must never do (SMS, calls, excluded apps, …). */
    fun refuses(raw: String): Boolean = refusesNormalized(normalize(raw))

    private fun refusesNormalized(normalized: String): Boolean {
        if (normalized.isBlank()) return false
        if (ExcludedQuickLaunch.namesPhrase(normalized)) return true
        val tokens = normalized.split(" ").filter { it.isNotBlank() }
        return forbidden.any { word ->
            if (" " in word) word in normalized else word in tokens
        }
    }
}

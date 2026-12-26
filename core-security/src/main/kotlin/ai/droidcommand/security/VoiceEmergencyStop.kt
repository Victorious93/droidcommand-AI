package ai.droidcommand.security

/**
 * Optional local voice stop. A matching phrase during an active run is routed through
 * [EmergencyStop] as [StopSource.VOICE]. Nothing is sent to a model. Off-run phrases are
 * ignored here so ordinary voice commands keep working.
 */
object VoiceEmergencyStop {
    private val phrases = setOf(
        "stop",
        "stop now",
        "emergency stop",
        "cancel",
        "halt",
        "stop that",
    )

    fun matches(phrase: String): Boolean {
        val compact = phrase.lowercase().trim().replace(Regex("[^a-z ]+"), " ").replace(Regex(" +"), " ").trim()
        return compact in phrases
    }
}

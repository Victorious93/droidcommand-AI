package ai.droidcommand.quickcommands

/**
 * Fixed allow-list of phone actions for Quick offline commands.
 *
 * Harmless actions (flashlight, battery, open a listed app, media volume) may offer
 * "don't ask again". Anything that changes interruption settings or sets an alarm
 * still needs a tap every time. Messaging, calls, payments, Wi-Fi, Bluetooth, and
 * the four excluded apps are not in this list.
 *
 * Idea only from Google AI Edge Gallery "Mobile Actions" (Apache-2.0). No source copied.
 */
enum class QuickRisk {
    /** Read-only or a harmless toggle. Confirm once; owner may skip later confirms. */
    HARMLESS,

    /** Still in this feature, but never skippable. */
    CONFIRM_ALWAYS,
}

data class QuickActionSpec(
    val id: String,
    val label: String,
    val whatItDoes: String,
    val risk: QuickRisk,
    val argumentKeys: Set<String> = emptySet(),
) {
    val allowsSkip: Boolean get() = risk == QuickRisk.HARMLESS
}

data class QuickMatch(
    val action: QuickActionSpec,
    val arguments: Map<String, String> = emptyMap(),
    val source: QuickMatchSource,
    val phrase: String,
) {
    fun confirmText(): String = buildString {
        append(action.whatItDoes)
        if (arguments.isNotEmpty()) {
            append(" (")
            append(arguments.entries.joinToString(", ") { "${it.key} ${it.value}" })
            append(")")
        }
        append(".")
    }
}

enum class QuickMatchSource {
    RULES,
    LOCAL_MODEL,
}

object QuickActions {
    val FLASHLIGHT_ON = QuickActionSpec(
        id = "flashlight_on",
        label = "Flashlight on",
        whatItDoes = "Turn on this phone's flashlight",
        risk = QuickRisk.HARMLESS,
    )
    val FLASHLIGHT_OFF = QuickActionSpec(
        id = "flashlight_off",
        label = "Flashlight off",
        whatItDoes = "Turn off this phone's flashlight",
        risk = QuickRisk.HARMLESS,
    )
    val BATTERY_STATUS = QuickActionSpec(
        id = "battery_status",
        label = "Battery",
        whatItDoes = "Show this phone's battery level",
        risk = QuickRisk.HARMLESS,
    )
    val VOLUME_UP = QuickActionSpec(
        id = "volume_up",
        label = "Volume up",
        whatItDoes = "Turn media volume up one step",
        risk = QuickRisk.HARMLESS,
    )
    val VOLUME_DOWN = QuickActionSpec(
        id = "volume_down",
        label = "Volume down",
        whatItDoes = "Turn media volume down one step",
        risk = QuickRisk.HARMLESS,
    )
    val VOLUME_MUTE = QuickActionSpec(
        id = "volume_mute",
        label = "Mute volume",
        whatItDoes = "Mute media volume",
        risk = QuickRisk.HARMLESS,
    )
    val OPEN_CAMERA = QuickActionSpec(
        id = "open_camera",
        label = "Open camera",
        whatItDoes = "Open the camera app",
        risk = QuickRisk.HARMLESS,
    )
    val OPEN_CLOCK = QuickActionSpec(
        id = "open_clock",
        label = "Open clock",
        whatItDoes = "Open the clock app",
        risk = QuickRisk.HARMLESS,
    )
    val OPEN_CALCULATOR = QuickActionSpec(
        id = "open_calculator",
        label = "Open calculator",
        whatItDoes = "Open the calculator app",
        risk = QuickRisk.HARMLESS,
    )
    val SET_ALARM = QuickActionSpec(
        id = "set_alarm",
        label = "Set alarm",
        whatItDoes = "Open the clock app to set an alarm",
        risk = QuickRisk.CONFIRM_ALWAYS,
        argumentKeys = setOf("hour", "minute"),
    )
    val DND_ON = QuickActionSpec(
        id = "dnd_on",
        label = "Do Not Disturb on",
        whatItDoes = "Turn on Do Not Disturb",
        risk = QuickRisk.CONFIRM_ALWAYS,
    )
    val DND_OFF = QuickActionSpec(
        id = "dnd_off",
        label = "Do Not Disturb off",
        whatItDoes = "Turn off Do Not Disturb",
        risk = QuickRisk.CONFIRM_ALWAYS,
    )

    val all: List<QuickActionSpec> = listOf(
        FLASHLIGHT_ON,
        FLASHLIGHT_OFF,
        BATTERY_STATUS,
        VOLUME_UP,
        VOLUME_DOWN,
        VOLUME_MUTE,
        OPEN_CAMERA,
        OPEN_CLOCK,
        OPEN_CALCULATOR,
        SET_ALARM,
        DND_ON,
        DND_OFF,
    )

    val byId: Map<String, QuickActionSpec> = all.associateBy { it.id }

    fun harmlessIds(): Set<String> = all.filter { it.allowsSkip }.map { it.id }.toSet()

    /** Names a local model might invent that must never run here. */
    val neverAllowedNames: Set<String> = setOf(
        "send_sms",
        "send_message",
        "sms",
        "call",
        "make_call",
        "dial",
        "pay",
        "purchase",
        "wifi_on",
        "wifi_off",
        "bluetooth_on",
        "bluetooth_off",
        "airplane_on",
        "set_brightness",
        "open_settings",
        "send_money",
        "delete",
        "wipe",
        "root",
        "open_victoryped",
        "open_victorlink64",
        "open_matchvictorious",
        "open_victorops_zombies",
    )
}

/** Packages this feature must never launch. Same four excluded inbound apps. */
object ExcludedQuickLaunch {
    val packages: Set<String> = setOf(
        "com.victorious.victoryped",
        "org.victoriousframework.victorlink64",
        "com.victorious.match",
        "com.victorious.zombie",
    )
    val displayNames: Set<String> = setOf(
        "victoryped",
        "victorlink64",
        "victor link 64",
        "matchvictorious",
        "match victorious",
        "victorops zombies",
        "victorops",
        "zombies",
    )

    fun isExcludedPackage(packageName: String): Boolean = packageName.lowercase() in packages

    fun namesPhrase(normalized: String): Boolean = displayNames.any { it in normalized }
}

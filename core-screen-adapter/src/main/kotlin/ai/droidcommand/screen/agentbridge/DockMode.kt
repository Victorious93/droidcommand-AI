package ai.droidcommand.screen.agentbridge

import ai.droidcommand.screen.supervised.BlockedButtons
import ai.droidcommand.screen.supervised.LabeledElement
import ai.droidcommand.screen.supervised.PhoneAction
import ai.droidcommand.screen.supervised.ScreenObservation
import ai.droidcommand.screen.supervised.ScrollDirection

/** What the phone can tell about the cable it is docked on. */
data class DockCable(
    /** The battery reports a power source. */
    val powered: Boolean,
    /** A computer has set up a USB data connection. A plain charger never does. */
    val computerLink: Boolean,
    /** Android's wireless debugging is on, which would let adb in without the cable. */
    val wirelessDebugging: Boolean = false,
) {
    /** Why dock requests are refused on this cable, or null when the cable is fine. */
    fun problem(): String? = when {
        !powered -> "The phone is not plugged in."
        !computerLink -> "The phone has power but no USB data link to a computer."
        wirelessDebugging -> "Wireless debugging is on. Turn it off so only the cable can reach the phone."
        else -> null
    }
}

/** The phone-side actions dock mode needs. Calls may block, so none are made on the main thread. */
interface DockPanel {
    /** True while this app last turned the panel off and has not turned it back on. */
    val dark: Boolean

    /** True while this app is keeping the phone awake on the cable. */
    val awake: Boolean

    /** Turns only the display panel off or on; the phone stays awake. False when this phone could not do it. */
    fun setPanel(on: Boolean): Boolean

    /** Keeps the phone from sleeping while it has power. False when this phone could not do it. */
    fun stayAwake(): Boolean

    /** Puts the owner's own stay-awake setting back. */
    fun release()
}

/**
 * Dock mode's switch: may a dock request run, and may the panel be dark? Pure logic; the Android side supplies the
 * switch, the cable and the panel.
 *
 * The owner gets the screen back by any of: pressing the power button or using emergency stop ([ownerTookScreen],
 * which also pauses dock mode until the cable is unplugged or the switch is turned off), unplugging, or turning the
 * switch off.
 */
class DockController(
    private val switchOn: () -> Boolean,
    private val cable: () -> DockCable,
    private val panel: DockPanel,
) {
    @Volatile
    var held: Boolean = false
        private set

    /** Why dock requests are refused right now, or null when they may run. */
    fun refusal(): String? {
        if (!switchOn()) return "Dock mode is off. The owner turns it on in DroidCommand AI under Advanced → Built-in features."
        if (held) return HELD_MESSAGE
        return cable().problem()
    }

    fun allowed(): Boolean = refusal() == null

    /** Call when the switch or the cable changes, and on start. Applies or undoes the stay-awake and panel state. */
    @Synchronized
    fun refresh() {
        val on = switchOn()
        val now = if (on) cable() else null
        // Unplugging (or switching off) ends the owner's hold: the next plug-in starts fresh.
        if (!on || now?.powered == false) held = false
        when {
            !on || now?.problem() != null -> restore()
            // Held after the power button: leave the panel to Android, the phone may be asleep.
            held -> if (panel.awake) panel.release()
            else -> panel.stayAwake()
        }
    }

    /** The dock agent was just shown a screen, so the panel may go dark. */
    @Synchronized
    fun darken(): Boolean {
        if (!allowed()) return false
        // Shizuku may have started after the cable was plugged in.
        if (!panel.awake) panel.stayAwake()
        return panel.setPanel(false)
    }

    /** Lights the panel: a step is the owner's, or they asked. Always allowed. */
    @Synchronized
    fun light(): Boolean = panel.setPanel(true)

    /**
     * The phone went to sleep. While it is being kept awake only the power button does that, so it is the owner. Without
     * stay-awake the screen just timed out and nothing changes.
     */
    @Synchronized
    fun screenWentOff() {
        if (!switchOn() || !panel.awake) return
        held = true
        panel.release()
    }

    /** The phone woke. After a hold, make sure the panel did not stay off from before. */
    @Synchronized
    fun screenCameOn() {
        if (held && panel.dark) panel.setPanel(true)
    }

    /** The owner stopped the run while the phone is awake. */
    @Synchronized
    fun ownerTookScreen() {
        if (!switchOn()) return
        held = true
        restore()
    }

    private fun restore() {
        if (panel.dark) panel.setPanel(true)
        if (panel.awake) panel.release()
    }

    companion object {
        const val HELD_MESSAGE =
            "The owner took the screen back. Dock mode is paused until the phone is unplugged and plugged in again, " +
                "or dock mode is turned off and on."
    }
}

/**
 * Extra hand-backs for dock mode, where no one taps Allow on each step. [HandBackDetector] still runs first and is
 * unchanged. These look only at the thing about to be tapped, so a feed with a Share button can still be read.
 */
object DockTapRules {
    /** Buttons that speak for the owner, agree to something, change an account or remove something. */
    val LABELS: Set<String> = setOf(
        "post", "share", "share now", "repost", "retweet", "reply", "reply all", "forward", "comment", "follow", "upload",
        "call", "voice call", "video call",
        "agree", "i agree", "accept", "accept all", "agree and continue", "accept and continue", "allow", "confirm",
        "sign up", "create account", "register", "join", "join now", "sign in", "log in", "login", "sign out", "log out",
        "continue with google", "continue with facebook", "continue with apple",
        "remove", "block", "report", "unsubscribe", "book", "order", "reserve", "transfer", "redeem", "claim",
        "turn off", "disable", "save password", "ok", "yes", "grant", "authorize",
    )

    /** Longest label, in words, that is still treated as a button when one of [LABELS] only starts or ends it. */
    private const val MAX_BUTTON_WORDS = 4

    /** Apps that can hand out shell or root access. Dock mode never taps or types in them. */
    val PACKAGES: Set<String> = setOf(
        "com.termux",
        "com.topjohnwu.magisk",
        "me.weishu.kernelsu",
        "moe.shizuku.privileged.api",
        "com.victorious.victorroot",
        "com.victorious.shizukuv",
    )

    private const val PACKAGE_REASON = "Dock mode does not work in terminal, root or Shizuku apps."

    /** Why this step is the owner's in dock mode, or null when it may run without asking. */
    fun refusal(action: PhoneAction, observation: ScreenObservation): String? = when (action) {
        is PhoneAction.Tap ->
            if (observation.packageName in PACKAGES) PACKAGE_REASON else tapRefusal(action, observation)
        is PhoneAction.Type -> PACKAGE_REASON.takeIf { observation.packageName in PACKAGES }
        is PhoneAction.OpenApp -> PACKAGE_REASON.takeIf { action.packageName in PACKAGES }
        is PhoneAction.Scroll ->
            if (action.direction == ScrollDirection.LEFT || action.direction == ScrollDirection.RIGHT) {
                "A sideways swipe can delete or archive things, so dock mode does not do it."
            } else {
                null
            }
        else -> null
    }

    private fun tapRefusal(action: PhoneAction.Tap, observation: ScreenObservation): String? {
        val target = observation.element(action.elementId) ?: return "That tap does not match anything on this screen."
        val labels = observation.elements
            .filter { it === target || contains(it.bounds, action.x, action.y) || inside(it, target.bounds) }
            .flatMap { listOf(it.text, it.contentDescription) }
            .map(BlockedButtons::normalize)
            .filter { it.isNotEmpty() }
        if (labels.isEmpty()) return "That button has no label, so dock mode cannot tell what it does."
        val risky = labels.firstNotNullOfOrNull { BlockedButtons.blockedLabel(it) ?: riskyLabel(it) }
        return risky?.let { "Dock mode does not tap '$it' for you." }
    }

    private fun riskyLabel(text: String): String? {
        if (text in LABELS) return text
        if (text.split(' ').size > MAX_BUTTON_WORDS) return null
        return LABELS.firstOrNull { text.startsWith("$it ") || text.endsWith(" $it") }
    }

    private val BOUNDS = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")

    private fun rect(bounds: String): List<Int>? = BOUNDS.find(bounds)?.groupValues?.drop(1)?.map { it.toInt() }

    private fun contains(bounds: String, x: Int, y: Int): Boolean {
        val (l, t, r, b) = rect(bounds) ?: return false
        return x in l..r && y in t..b
    }

    private fun inside(element: LabeledElement, outer: String): Boolean {
        val (l, t, r, b) = rect(element.bounds) ?: return false
        val (ol, ot, or, ob) = rect(outer) ?: return false
        return l >= ol && t >= ot && r <= or && b <= ob
    }
}

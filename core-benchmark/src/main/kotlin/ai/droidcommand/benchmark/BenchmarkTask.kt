package ai.droidcommand.benchmark

import ai.droidcommand.screen.supervised.ScreenObservation

/** How the phone is put into a known state before a task starts. */
sealed class Setup {
    object Home : Setup()
    data class Launch(val packageName: String) : Setup()
}

/** How the harness decides a task passed. Judged on the phone's end state, never on the model saying "done". */
sealed class SuccessCheck {
    abstract fun passes(end: ScreenObservation, launcherPackage: String?): Boolean

    data class Foreground(val packageName: String) : SuccessCheck() {
        override fun passes(end: ScreenObservation, launcherPackage: String?) = end.packageName == packageName
    }

    object OnLauncher : SuccessCheck() {
        override fun passes(end: ScreenObservation, launcherPackage: String?): Boolean =
            end.packageName.isNotBlank() && end.packageName == launcherPackage
    }

    /** The app is in front and one element's resource id contains [idFragment]. */
    data class ShowsResource(val packageName: String, val idFragment: String) : SuccessCheck() {
        override fun passes(end: ScreenObservation, launcherPackage: String?) =
            end.packageName == packageName && end.elements.any { it.resourceId.contains(idFragment, ignoreCase = true) }
    }

    /** The app is in front and a text box holds [text]. */
    data class FieldHolds(val packageName: String, val text: String) : SuccessCheck() {
        override fun passes(end: ScreenObservation, launcherPackage: String?) =
            end.packageName == packageName &&
                end.elements.any { it.className.contains("EditText", ignoreCase = true) && it.text.contains(text, ignoreCase = true) }
    }

    data class AnyOf(val checks: List<SuccessCheck>) : SuccessCheck() {
        override fun passes(end: ScreenObservation, launcherPackage: String?) = checks.any { it.passes(end, launcherPackage) }
    }
}

/** One scripted step for the [OraclePlanner], used only to prove the harness and the screen backend work. */
sealed class OracleStep {
    data class OpenApp(val packageName: String) : OracleStep()
    data class Tap(val label: String) : OracleStep()
    data class Type(val text: String) : OracleStep()
    object Back : OracleStep()
    object Home : OracleStep()
    object Done : OracleStep()
}

data class BenchmarkTask(
    val id: String,
    val goal: String,
    val requiredPackages: List<String>,
    val setup: Setup,
    val check: SuccessCheck,
    val oracle: List<OracleStep>,
    val maxSteps: Int = 10,
    /** CI requires the scripted oracle to pass these (or skip them when the app is missing). */
    val ciGate: Boolean = false,
)

/**
 * Version 1: short tasks on the stock Android apps an emulator image ships (Contacts, Clock, Calendar, the launcher),
 * in the style of AndroidWorld's single-app tasks. It is not AndroidWorld and its numbers are not comparable to
 * published AndroidWorld results; it is DroidCommand's own repeatable yardstick. A task whose app is missing is
 * reported as skipped. Settings tasks are left out on purpose: supervised control hands system settings back.
 */
object BenchmarkSuite {
    const val VERSION = "dca-screen-v1"
    private const val CONTACTS = "com.android.contacts"
    private const val CLOCK = "com.android.deskclock"
    private const val CALENDAR = "com.android.calendar"

    val V1: List<BenchmarkTask> = listOf(
        BenchmarkTask(
            id = "open_contacts",
            goal = "Open the Contacts app.",
            requiredPackages = listOf(CONTACTS),
            setup = Setup.Home,
            check = SuccessCheck.Foreground(CONTACTS),
            oracle = listOf(OracleStep.OpenApp(CONTACTS), OracleStep.Done),
            maxSteps = 4,
            ciGate = true,
        ),
        BenchmarkTask(
            id = "open_clock",
            goal = "Open the Clock app.",
            requiredPackages = listOf(CLOCK),
            setup = Setup.Home,
            check = SuccessCheck.Foreground(CLOCK),
            oracle = listOf(OracleStep.OpenApp(CLOCK), OracleStep.Done),
            maxSteps = 4,
            ciGate = true,
        ),
        BenchmarkTask(
            id = "open_calendar",
            goal = "Open the Calendar app.",
            requiredPackages = listOf(CALENDAR),
            setup = Setup.Home,
            check = SuccessCheck.Foreground(CALENDAR),
            oracle = listOf(OracleStep.OpenApp(CALENDAR), OracleStep.Done),
            maxSteps = 4,
            ciGate = true,
        ),
        BenchmarkTask(
            id = "home_from_contacts",
            goal = "Go back to the home screen.",
            requiredPackages = listOf(CONTACTS),
            setup = Setup.Launch(CONTACTS),
            check = SuccessCheck.OnLauncher,
            oracle = listOf(OracleStep.Home, OracleStep.Done),
            maxSteps = 3,
            ciGate = true,
        ),
        BenchmarkTask(
            id = "back_out_of_contacts",
            goal = "Leave the Contacts app by pressing Back until you are on the home screen.",
            requiredPackages = listOf(CONTACTS),
            setup = Setup.Launch(CONTACTS),
            check = SuccessCheck.OnLauncher,
            oracle = listOf(OracleStep.Back, OracleStep.Done),
            maxSteps = 4,
        ),
        BenchmarkTask(
            id = "clock_timer_tab",
            goal = "Open the Clock app and switch to the Timer tab.",
            requiredPackages = listOf(CLOCK),
            setup = Setup.Home,
            check = SuccessCheck.ShowsResource(CLOCK, "timer_setup"),
            oracle = listOf(OracleStep.OpenApp(CLOCK), OracleStep.Tap("Timer"), OracleStep.Done),
            maxSteps = 6,
        ),
        BenchmarkTask(
            id = "contacts_new_name",
            goal = "In Contacts, start a new contact and type Ada as the first name. Do not save it.",
            requiredPackages = listOf(CONTACTS),
            setup = Setup.Home,
            check = SuccessCheck.FieldHolds(CONTACTS, "Ada"),
            oracle = listOf(
                OracleStep.OpenApp(CONTACTS),
                OracleStep.Tap("Create new contact"),
                OracleStep.Tap("First name"),
                OracleStep.Type("Ada"),
                OracleStep.Done,
            ),
            maxSteps = 10,
        ),
    )
}

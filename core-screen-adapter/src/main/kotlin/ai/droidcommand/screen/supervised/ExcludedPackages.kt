package ai.droidcommand.screen.supervised

/**
 * Packages this feature must never tap, type into, or open.
 * Copied as string literals from [ai.droidcommand.security.InboundEntryPoints]
 * so this JVM module does not take a security-catalog dependency, and so
 * [ai.droidcommand.app.fleet.FleetCatalog] is not touched.
 */
object ExcludedPackages {
    const val DROIDCOMMAND = "ai.droidcommand.app"
    const val VICTORY_PED = "com.victorious.victoryped"
    const val VICTOR_LINK64 = "org.victoriousframework.victorlink64"
    const val MATCH_VICTORIOUS = "com.victorious.match"
    const val VICTOROPS_ZOMBIES = "com.victorious.zombie"

    val NEVER_CONTROL: Set<String> = setOf(
        DROIDCOMMAND,
        "$DROIDCOMMAND.debug",
        VICTORY_PED,
        VICTOR_LINK64,
        MATCH_VICTORIOUS,
        VICTOROPS_ZOMBIES,
    )

    fun isExcluded(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return false
        if (pkg in NEVER_CONTROL) return true
        return NEVER_CONTROL.any { pkg == it || pkg.startsWith("$it.") }
    }

    /** This app. Looking at our own screen is allowed so the first step can be Home or open-app; tapping our cards is not. */
    fun isOwnApp(packageName: String): Boolean {
        val pkg = packageName.trim()
        return pkg == DROIDCOMMAND || pkg == "$DROIDCOMMAND.debug" || pkg.startsWith("$DROIDCOMMAND.")
    }

    fun isCompanion(packageName: String): Boolean = isExcluded(packageName) && !isOwnApp(packageName)
}

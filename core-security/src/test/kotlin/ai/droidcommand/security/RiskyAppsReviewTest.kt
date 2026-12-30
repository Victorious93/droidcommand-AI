package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RiskyAppsReviewTest {
    private fun app(
        pkg: String,
        system: Boolean = false,
        installer: String? = RiskyAppsReview.PLAY_STORE,
        install: Boolean? = false,
        a11y: Boolean = false,
        admin: Boolean = false,
        notif: Boolean? = false,
        overlay: Boolean? = false,
        new: Boolean = false,
    ) = AppFacts(pkg, pkg.substringAfterLast('.'), system, installer, install, a11y, admin, notif, overlay, new)

    private fun find(apps: List<AppFacts>, id: String, readable: Boolean = true) =
        RiskyAppsReview.review(apps, "ai.droidcommand", readable).single { it.id == id }

    @Test
    fun cleanPhoneIsAllGood() {
        val all = RiskyAppsReview.review(listOf(app("com.example.maps")), "ai.droidcommand", true)
        assertEquals(7, all.size)
        assertTrue(all.all { it.result == CheckResult.GOOD }, all.toString())
    }

    @Test
    fun sideloadedAppsAreListedNotCalledMalware() {
        val f = find(listOf(app("com.victorious.bots", installer = null), app("org.fdroid.fdroid", installer = "org.fdroid.fdroid"), app("com.example.maps")), "apps_outside_play")
        assertEquals(CheckResult.INFO, f.result)
        assertEquals("Installed outside the Play Store (2)", f.title)
        assertEquals("Make sure you meant to install these: bots, fdroid.", f.detail)
    }

    @Test
    fun systemAppsAndThisAppAreLeftOut() {
        val apps = listOf(app("com.android.systemui", system = true, a11y = true, overlay = true), app("ai.droidcommand", a11y = true))
        assertEquals(CheckResult.GOOD, find(apps, "apps_accessibility").result)
        assertEquals(CheckResult.GOOD, find(apps, "apps_draw_over").result)
    }

    @Test
    fun eachPowerIsFlagged() {
        val apps = listOf(app("x.spy", install = true, a11y = true, admin = true, notif = true, overlay = true))
        assertEquals(CheckResult.ATTENTION, find(apps, "apps_install_others").result)
        assertEquals(CheckResult.ATTENTION, find(apps, "apps_accessibility").result)
        assertEquals(CheckResult.ATTENTION, find(apps, "apps_device_admin").result)
        assertEquals(CheckResult.ATTENTION, find(apps, "apps_notifications").result)
        assertEquals(CheckResult.INFO, find(apps, "apps_draw_over").result)
        assertTrue(find(apps, "apps_notifications").detail.contains("including codes"))
    }

    @Test
    fun unknownStatesAreNotCountedAsHits() {
        val apps = listOf(app("x.a", install = null, notif = null, overlay = null))
        assertEquals(CheckResult.GOOD, find(apps, "apps_install_others").result)
        assertEquals(CheckResult.UNKNOWN, find(apps, "apps_notifications", readable = false).result)
    }

    @Test
    fun newInstallsIncludeSystemUpdatesButNotThisApp() {
        val apps = listOf(app("com.android.chrome", system = true, new = true), app("x.game", new = true), app("ai.droidcommand", new = true))
        val f = find(apps, "apps_new")
        assertEquals("New or updated since your last check (2)", f.title)
        assertEquals("Installed or updated since your last check: chrome, game.", f.detail)
    }

    @Test
    fun longListsAreCut() {
        val apps = (1..11).map { app("x.app$it", installer = null) }
        val f = find(apps, "apps_outside_play")
        assertTrue(f.detail.endsWith(", and 3 more."), f.detail)
    }

    @Test
    fun installerLabels() {
        assertEquals("Play Store", RiskyAppsReview.installerLabel(RiskyAppsReview.PLAY_STORE))
        assertEquals("no installer recorded", RiskyAppsReview.installerLabel(null))
        assertEquals("org.fdroid.fdroid", RiskyAppsReview.installerLabel("org.fdroid.fdroid"))
    }
}

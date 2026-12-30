package ai.droidcommand.app.phonesecurity

import ai.droidcommand.fleet.messenger.IslandWipeState
import ai.droidcommand.root.SuClientFamily
import ai.droidcommand.root.SuClientReport
import ai.droidcommand.security.CheckResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FleetSecurityRowsTest {
    @Test
    fun rootRowBeforeAndAfterTheCheck() {
        assertTrue(FleetSecurityRows.root(null).detail.contains("VictorSuite asks you to allow it first"))
        val magisk = FleetSecurityRows.root(SuClientReport(SuClientFamily.MAGISK, "27.0"))
        assertEquals(CheckResult.INFO, magisk.result)
        assertEquals("Rooted with Magisk 27.0, as its su reports itself.", magisk.detail)
        assertEquals("Rooted with APatch, as its su reports itself.", FleetSecurityRows.root(SuClientReport(SuClientFamily.APATCH, null)).detail)
        val off = FleetSecurityRows.root(SuClientReport(SuClientFamily.UNAVAILABLE, null, "it was declined in VictorSuite"))
        assertEquals(CheckResult.UNKNOWN, off.result)
        assertTrue(off.detail.startsWith("Couldn't check: it was declined in VictorSuite."), off.detail)
        assertEquals(CheckResult.INFO, FleetSecurityRows.root(SuClientReport(SuClientFamily.UNKNOWN, null)).result)
    }

    @Test
    fun islandRowStates() {
        assertTrue(FleetSecurityRows.island(null, null).detail.contains("Tap Check Island"))
        assertEquals(CheckResult.UNKNOWN, FleetSecurityRows.island(null, "no answer from VictorLaunch").result)
        assertEquals("Couldn't read VictorLaunch: no answer from VictorLaunch.", FleetSecurityRows.island(null, "no answer from VictorLaunch").detail)
        assertEquals(CheckResult.INFO, FleetSecurityRows.island(IslandWipeState(available = false), null).result)
        assertEquals("No Island profile is set up in VictorLaunch.", FleetSecurityRows.island(IslandWipeState(available = true, workProfile = false), null).detail)
        val set = FleetSecurityRows.island(IslandWipeState(available = true, workProfile = true, enabled = true, timeoutHours = 72, remoteWipeEnabled = true), null)
        assertEquals(CheckResult.GOOD, set.result)
        assertEquals("Island is set up. Inactivity wipe on (72 hours), remote wipe on, whole-phone wipe off.", set.detail)
        assertEquals(CheckResult.ATTENTION, FleetSecurityRows.island(IslandWipeState(available = true, workProfile = true, wipePending = true), null).result)
        // A problem wins over a stale state, so an old reading is never shown as current.
        assertEquals(CheckResult.UNKNOWN, FleetSecurityRows.island(IslandWipeState(available = true, workProfile = true), "no answer").result)
    }
}

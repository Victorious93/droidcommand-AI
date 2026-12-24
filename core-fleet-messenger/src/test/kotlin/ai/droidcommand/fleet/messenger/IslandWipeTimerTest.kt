package ai.droidcommand.fleet.messenger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IslandWipeTimerTest {
    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun `set parameters carry only enabled and the hours, inside VictorLaunch's limits`() {
        val on = IslandWipeTimer.setParameters(true).getOrThrow()
        assertEquals(setOf("enabled", "timeout_hours"), on.keys)
        assertEquals("72", on["timeout_hours"].toString())
        assertEquals("true", on["enabled"].toString())
        assertTrue(IslandWipeTimer.setParameters(true, 2).isSuccess)
        assertTrue(IslandWipeTimer.setParameters(true, 720).isSuccess)
        assertTrue(IslandWipeTimer.setParameters(true, 1).isFailure)
        assertTrue(IslandWipeTimer.setParameters(false, 721).isFailure)
    }

    @Test
    fun `the reported state is read field by field and wrong types are ignored`() {
        val s = IslandWipeTimer.parseState(
            json("""{"available":true,"enabled":true,"timeout_hours":48,"remaining_minutes":600,"work_profile":true,"screen_lock":true,"default_home":false,"warnings_can_show":false,"wipe_pending":false}"""),
        )!!
        assertEquals(48L, s.timeoutHours)
        assertEquals(600L, s.remainingMinutes)
        assertTrue(s.enabled && s.workProfile && s.screenLock)
        assertEquals(2, s.problems().size) // not the default home app, and warnings can't show
        assertNull(IslandWipeTimer.parseState(json("""{"enabled":true}""")))
        assertNull(IslandWipeTimer.parseState(json("""{"available":"true"}""")))
        val old = IslandWipeTimer.parseState(json("""{"available":false}"""))!!
        assertEquals(listOf("This VictorLaunch doesn't have the inactivity wipe yet. Update VictorLaunch."), old.problems())
        val odd = IslandWipeTimer.parseState(json("""{"available":true,"enabled":"yes","timeout_hours":"72"}"""))!!
        assertEquals(false, odd.enabled)
        assertEquals(72L, odd.timeoutHours)
    }

    @Test
    fun `the log keeps the newest entries first and stays bounded`() {
        var log = emptyList<IslandWipeLogEntry>()
        repeat(60) { log = IslandWipeLogEntry.append(log, IslandWipeLogEntry(it.toLong(), "turn on", "approved")) }
        assertEquals(IslandWipeLogEntry.MAX_ENTRIES, log.size)
        assertEquals(59L, log.first().atMs)
    }

    @Test
    fun `VictorLaunch's wipe timer ops are reachable only on their gated paths`() {
        val spec = ExternalNodeCatalog.VICTOR_LAUNCH
        assertTrue(ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_SET in spec.approvalGatedOperations)
        assertTrue(ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_GET in spec.ownerGrantedReadOperations)
        assertTrue(!spec.isLiveAllowed(ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_SET))
        assertTrue(!spec.isLiveAllowed(ExternalNodeCatalog.VICTOR_LAUNCH_WIPE_TIMER_GET))
    }
}

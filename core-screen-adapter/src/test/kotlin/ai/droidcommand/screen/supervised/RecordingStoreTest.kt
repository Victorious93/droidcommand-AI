package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingStoreTest {
    private val recording = PhoneRecording(
        id = "rec-1",
        name = "Open search",
        goal = "open search",
        createdAtMs = 1L,
        sourceRunId = "run-1",
        enabled = true,
        imported = false,
        steps = listOf(
            RecordedStep(index = 1, kind = RecordedKind.HOME, reason = "home"),
        ),
    )

    @Test
    fun `imported recordings start disabled and keep their steps`() {
        val store = InMemoryRecordingStore()
        val json = RecordingCodec.encode(recording)
        val imported = store.importJson(json, "rec-imported") as ImportResult.Ok
        assertEquals("rec-imported", imported.recording.id)
        assertFalse(imported.recording.enabled)
        assertTrue(imported.recording.imported)
        assertEquals(1, imported.recording.steps.size)
        assertEquals(RecordedKind.HOME, imported.recording.steps[0].kind)
        val saved = store.get("rec-imported")
        assertFalse(saved!!.enabled)
        val replay = ReplayRun(enabled = { true }).start(saved)
        assertIs<ReplayDecision.Denied>(replay)
    }

    @Test
    fun `rename export and confirmed delete`() {
        val store = InMemoryRecordingStore()
        store.save(recording)
        assertTrue(store.rename("rec-1", "Maps search"))
        assertEquals("Maps search", store.get("rec-1")?.name)
        val exported = store.exportJson("rec-1")
        assertTrue(exported!!.contains("Maps search"))
        assertFalse(exported.contains("password"))
        assertTrue(store.delete("rec-1"))
        assertNull(store.get("rec-1"))
        assertFalse(store.delete("rec-1"))
    }

    @Test
    fun `owner can turn an imported recording on after seeing the steps`() {
        val store = InMemoryRecordingStore()
        store.importJson(RecordingCodec.encode(recording), "rec-imported")
        assertFalse(store.get("rec-imported")!!.enabled)
        assertEquals(1, store.get("rec-imported")!!.steps.size)
        assertTrue(store.setEnabled("rec-imported", true))
        val started = ReplayRun(enabled = { true }).start(store.get("rec-imported")!!)
        assertIs<ReplayDecision.ShowSteps>(started)
    }
}

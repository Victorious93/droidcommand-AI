package ai.droidcommand.app.automation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VictorTaskerReviewScheduleTest {
    @Test
    fun `schedule supports only bounded hourly or daily review periods`() {
        assertTrue(VictorTaskerReviewSchedule.validInterval(60))
        assertTrue(VictorTaskerReviewSchedule.validInterval(1440))
        assertFalse(VictorTaskerReviewSchedule.validInterval(0))
        assertFalse(VictorTaskerReviewSchedule.validInterval(1))
        assertFalse(VictorTaskerReviewSchedule.validInterval(-15))
        assertFalse(VictorTaskerReviewSchedule.validInterval(100000))
    }

    @Test
    fun `only stable workflow IDs are eligible for persisted schedules`() {
        assertTrue(VictorTaskerReviewSchedule.validId("134e2eab-10b1-4b5d-ad33-3e6788e07c20"))
        assertFalse(VictorTaskerReviewSchedule.validId(""))
        assertFalse(VictorTaskerReviewSchedule.validId("x\ny"))
        assertFalse(VictorTaskerReviewSchedule.validId("a".repeat(129)))
    }

    @Test
    fun `scheduled review queue is deduplicated and rejects invalid IDs`() {
        val ids = listOf("workflow-1", "workflow-1", "workflow-2", "bad\nid")
        assertEquals(listOf("workflow-1", "workflow-2"), VictorTaskerReviewQueue.normalize(ids))
        assertEquals(listOf("workflow-1"), VictorTaskerReviewQueue.add(listOf("workflow-1"), "workflow-1"))
        assertEquals(listOf("workflow-1"), VictorTaskerReviewQueue.add(listOf("workflow-1"), "../bad"))
        assertEquals(listOf("workflow-1", "workflow-2"), VictorTaskerReviewQueue.add(listOf("workflow-1"), "workflow-2"))
    }

    @Test
    fun `bounded queue refuses overflow rather than replacing pending owner reviews`() {
        val full = (1..20).map { "workflow-$it" }
        assertEquals(full, VictorTaskerReviewQueue.add(full, "workflow-new"))
        assertEquals(20, VictorTaskerReviewQueue.normalize((1..50).map { "workflow-$it" }).size)
    }
}

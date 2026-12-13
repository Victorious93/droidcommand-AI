package ai.droidcommand.checkins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CheckInValidatorTest {
    private val now = 1_700_000_000_000L

    @Test
    fun `a daily check-in with a short prompt is accepted`() {
        val draft = CheckInValidator.create(
            prompt = "Summarize anything new in my fleet repos",
            schedule = CheckInSchedule.DailyAt(9, 30),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        val ok = assertIs<CheckInDraft.Ok>(draft)
        assertEquals("Summarize anything new in my fleet repos", ok.checkIn.prompt)
        assertEquals(CheckInSchedule.DailyAt(9, 30), ok.checkIn.schedule)
        assertEquals(false, ok.checkIn.paused)
    }

    @Test
    fun `every N hours below the minimum is rejected`() {
        val draft = CheckInValidator.create(
            prompt = "ping",
            schedule = CheckInSchedule.EveryHours(0),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        val invalid = assertIs<CheckInDraft.Invalid>(draft)
        assertTrue(invalid.message.contains("1 hour"), invalid.message)
    }

    @Test
    fun `every 1 hour is the shortest allowed repeat`() {
        val draft = CheckInValidator.create(
            prompt = "ping",
            schedule = CheckInSchedule.EveryHours(1),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        assertIs<CheckInDraft.Ok>(draft)
    }

    @Test
    fun `an 11th check-in is rejected even if the prompt is valid`() {
        val draft = CheckInValidator.create(
            prompt = "ok",
            schedule = CheckInSchedule.EveryHours(2),
            existingCount = CheckInLimits.MAX_CHECK_INS,
            nowMillis = now,
            id = "abc123abc123",
        )
        val invalid = assertIs<CheckInDraft.Invalid>(draft)
        assertTrue(invalid.message.contains("10"), invalid.message)
    }

    @Test
    fun `an empty prompt is rejected`() {
        val draft = CheckInValidator.create(
            prompt = "   ",
            schedule = CheckInSchedule.EveryHours(2),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        assertIs<CheckInDraft.Invalid>(draft)
    }

    @Test
    fun `a prompt over the cap is rejected`() {
        val draft = CheckInValidator.create(
            prompt = "x".repeat(CheckInLimits.MAX_PROMPT_CHARS + 1),
            schedule = CheckInSchedule.EveryHours(2),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        assertIs<CheckInDraft.Invalid>(draft)
    }

    @Test
    fun `an invalid daily time is rejected`() {
        val draft = CheckInValidator.create(
            prompt = "ok",
            schedule = CheckInSchedule.DailyAt(24, 0),
            existingCount = 0,
            nowMillis = now,
            id = "abc123abc123",
        )
        assertIs<CheckInDraft.Invalid>(draft)
    }
}

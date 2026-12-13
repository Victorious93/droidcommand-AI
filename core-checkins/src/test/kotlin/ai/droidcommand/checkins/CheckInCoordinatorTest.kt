package ai.droidcommand.checkins

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CheckInCoordinatorTest {
    private class ScriptedAsk(private val next: () -> CheckInLlmOutcome) : CheckInAsk {
        val prompts = ArrayList<String>()
        override fun complete(prompt: String): CheckInLlmOutcome {
            prompts += prompt
            return next()
        }
    }

    private fun world(
        ask: CheckInAsk = ScriptedAsk { CheckInLlmOutcome.Text("hello") },
        enabled: Boolean = true,
        now: Long = 1_700_000_000_000L,
        notify: Boolean = true,
    ): Triple<CheckInCoordinator, InMemoryCheckInWorkQueue, InMemoryCheckInHistoryStore> {
        val store = InMemoryCheckInStore()
        val history = InMemoryCheckInHistoryStore()
        val queue = InMemoryCheckInWorkQueue()
        val on = booleanArrayOf(enabled)
        val coordinator = CheckInCoordinator(
            store = store,
            history = history,
            queue = queue,
            ask = ask,
            enabled = { on[0] },
            clock = { now },
            zone = { ZoneOffset.UTC },
            canNotify = { notify },
        )
        return Triple(coordinator, queue, history)
    }

    @Test
    fun `turning the master off cancels every scheduled run`() {
        val (coordinator, queue, _) = world()
        val created = assertIs<CheckInDraft.Ok>(
            coordinator.create("Summarize fleet", CheckInSchedule.EveryHours(2)),
        )
        assertEquals(setOf(CheckInWorkNames.of(created.checkIn.id)), queue.scheduledNames())
        coordinator.applyMaster(false)
        assertTrue(queue.scheduledNames().isEmpty())
    }

    @Test
    fun `paused and deleted check-ins are not scheduled`() {
        val (coordinator, queue, _) = world()
        val created = assertIs<CheckInDraft.Ok>(
            coordinator.create("ping", CheckInSchedule.EveryHours(3)),
        )
        val id = created.checkIn.id
        coordinator.pause(id, true)
        assertTrue(queue.scheduledNames().isEmpty())
        coordinator.pause(id, false)
        assertEquals(setOf(CheckInWorkNames.of(id)), queue.scheduledNames())
        coordinator.delete(id)
        assertTrue(queue.scheduledNames().isEmpty())
        assertTrue(coordinator.list().isEmpty())
    }

    @Test
    fun `cap of 10 is enforced at create`() {
        val (coordinator, _, _) = world()
        repeat(CheckInLimits.MAX_CHECK_INS) { i ->
            assertIs<CheckInDraft.Ok>(coordinator.create("p$i", CheckInSchedule.EveryHours(2)))
        }
        assertIs<CheckInDraft.Invalid>(coordinator.create("one more", CheckInSchedule.EveryHours(2)))
        assertEquals(CheckInLimits.MAX_CHECK_INS, coordinator.list().size)
    }

    @Test
    fun `a successful run saves a note and does not schedule another extra run`() {
        val ask = ScriptedAsk { CheckInLlmOutcome.Text("fleet is quiet") }
        val (coordinator, queue, history) = world(ask = ask)
        val created = assertIs<CheckInDraft.Ok>(
            coordinator.create("Summarize fleet", CheckInSchedule.EveryHours(2)),
        )
        val scheduled = queue.scheduledNames()
        val result = coordinator.fire(created.checkIn.id, attempt = 0)
        val saved = assertIs<CheckInFire.Saved>(result)
        assertTrue(saved.note.ok)
        assertEquals("fleet is quiet", saved.note.text)
        assertEquals(1, history.list().size)
        assertEquals(scheduled, queue.scheduledNames())
        assertTrue(ask.prompts.single().contains(CheckInPrompt.SYSTEM))
        assertTrue(ask.prompts.single().contains("Summarize fleet"))
        assertTrue(ask.prompts.none { it.contains("You may call tools") })
    }

    @Test
    fun `a missing provider is a failure note with no retry`() {
        val ask = ScriptedAsk { CheckInLlmOutcome.NotConfigured("No API key for Groq. Add one in Settings.") }
        val (coordinator, _, history) = world(ask = ask)
        val created = assertIs<CheckInDraft.Ok>(coordinator.create("ping", CheckInSchedule.EveryHours(1)))
        val result = coordinator.fire(created.checkIn.id, attempt = 0)
        val saved = assertIs<CheckInFire.Saved>(result)
        assertFalse(saved.note.ok)
        assertTrue(saved.note.text.contains("No API key"))
        assertEquals(1, history.list().size)
    }

    @Test
    fun `transient failures retry until the cap then save one failure note`() {
        val ask = ScriptedAsk { CheckInLlmOutcome.Failed("network down") }
        val (coordinator, _, history) = world(ask = ask)
        val created = assertIs<CheckInDraft.Ok>(coordinator.create("ping", CheckInSchedule.EveryHours(1)))
        assertIs<CheckInFire.Retry>(coordinator.fire(created.checkIn.id, attempt = 0))
        assertIs<CheckInFire.Retry>(coordinator.fire(created.checkIn.id, attempt = 1))
        val last = assertIs<CheckInFire.Saved>(coordinator.fire(created.checkIn.id, attempt = 2))
        assertFalse(last.note.ok)
        assertEquals("network down", last.note.text)
        assertEquals(1, history.list().size)
        assertEquals(CheckInLimits.MAX_ATTEMPTS, ask.prompts.size)
    }

    @Test
    fun `an overlapping fire of the same check-in is skipped and does not chain`() {
        val holder = arrayOfNulls<CheckInCoordinator>(1)
        val createdId = arrayOfNulls<String>(1)
        val ask = CheckInAsk {
            val nested = holder[0]!!.fire(createdId[0]!!, 0)
            assertIs<CheckInFire.Skipped>(nested)
            CheckInLlmOutcome.Text("outer")
        }
        val (coordinator, _, history) = world(ask = ask)
        holder[0] = coordinator
        val created = assertIs<CheckInDraft.Ok>(coordinator.create("ping", CheckInSchedule.EveryHours(1)))
        createdId[0] = created.checkIn.id
        val outer = coordinator.fire(created.checkIn.id, 0)
        assertIs<CheckInFire.Saved>(outer)
        assertEquals(1, history.list().size)
    }

    @Test
    fun `master off skips a fire and cancels work`() {
        val ask = ScriptedAsk { CheckInLlmOutcome.Text("should not run") }
        val store = InMemoryCheckInStore()
        val history = InMemoryCheckInHistoryStore()
        val queue = InMemoryCheckInWorkQueue()
        val checkIn = assertIs<CheckInDraft.Ok>(
            CheckInValidator.create("ping", CheckInSchedule.EveryHours(1), 0, 1L, id = "abc123abc123"),
        ).checkIn
        store.save(checkIn)
        val gated = CheckInCoordinator(
            store = store,
            history = history,
            queue = queue,
            ask = ask,
            enabled = { false },
            clock = { 1L },
            zone = { ZoneOffset.UTC },
        )
        queue.upsert(CheckInWorkPlanner.spec(checkIn, 1L, ZoneOffset.UTC))
        assertIs<CheckInFire.Skipped>(gated.fire(checkIn.id, 0))
        assertTrue(queue.scheduledNames().isEmpty())
        assertTrue(ask.prompts.isEmpty())
        assertTrue(history.list().isEmpty())
    }

    @Test
    fun `denied notifications still save the result with a notice`() {
        val (coordinator, _, history) = world(notify = false)
        val created = assertIs<CheckInDraft.Ok>(coordinator.create("ping", CheckInSchedule.EveryHours(1)))
        val saved = assertIs<CheckInFire.Saved>(coordinator.fire(created.checkIn.id, 0))
        assertEquals(CheckInCoordinator.NOTIFICATIONS_OFF_NOTICE, saved.note.notice)
        assertEquals(CheckInCoordinator.NOTIFICATIONS_OFF_NOTICE, history.list().single().notice)
    }

    @Test
    fun `daily work uses a 24 hour period and a delay until the next time`() {
        val spec = CheckInWorkPlanner.spec(
            CheckIn("abc123abc123", "ping", CheckInSchedule.DailyAt(9, 0), createdAtMillis = 0L),
            // 2024-01-01 12:00 UTC
            nowMillis = 1_704_110_400_000L,
            zone = ZoneOffset.UTC,
        )
        assertEquals(24L, spec.intervalHours)
        assertTrue(spec.initialDelayMs > 0L)
        assertTrue(spec.requiresBatteryNotLow)
        assertEquals(CheckInWorkNames.of("abc123abc123"), spec.uniqueName)
        assertEquals("abc123abc123", CheckInWorkNames.idFrom(spec.uniqueName))
    }

    @Test
    fun `every-hours work uses that interval and no delay`() {
        val spec = CheckInWorkPlanner.spec(
            CheckIn("abc123abc123", "ping", CheckInSchedule.EveryHours(3), createdAtMillis = 0L),
            nowMillis = 1L,
        )
        assertEquals(3L, spec.intervalHours)
        assertEquals(0L, spec.initialDelayMs)
        assertTrue(spec.requiresBatteryNotLow)
    }
}

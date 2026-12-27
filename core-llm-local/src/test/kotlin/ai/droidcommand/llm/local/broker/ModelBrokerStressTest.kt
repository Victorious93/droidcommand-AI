package ai.droidcommand.llm.local.broker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelBrokerStressTest {
    private val sec = 1000L
    private val min = 60 * sec

    private fun job(
        id: String,
        lane: Lane = Lane.GENERAL,
        task: String = "file-category",
        deadline: DeadlineClass = DeadlineClass.SOON,
        at: Long = 0,
        runMs: Long = 10 * sec,
        heavy: Boolean = false,
        big: Boolean = false,
        extraRamMb: Int = 0,
        requester: String = "app",
        scheduledFor: Long? = null,
        watchdogMs: Long? = null,
    ) = ModelJob(
        id = id, lane = lane, task = task, requester = requester, deadlineClass = deadline, submittedAtMs = at,
        scheduledForMs = scheduledFor, estimatedRunMs = runMs, heavy = heavy, big = big, extraRamMb = extraRamMb,
        watchdogMs = watchdogMs,
    )

    private fun sms(id: String, at: Long = 0, runMs: Long = 5 * sec, deadline: DeadlineClass = DeadlineClass.HARD) =
        job(id, lane = Lane.VICTOR_SMS, task = "sms-reply", deadline = deadline, at = at, runMs = runMs, requester = "victorsms")

    @Test
    fun defaultsAreSafe() {
        val s = AdvancedModelSettings.defaults()
        assertTrue(s.smsPriorityLock)
        assertTrue(s.interruptAllowList.isEmpty())
        assertEquals(1200, s.ramBudgetMb4Gb)
        assertEquals(800, s.ramBudgetMb3Gb)
        assertEquals(20, s.headroomPercent)
        assertEquals(960, s.usableRamMb(PhoneRamClass.PHONE_4GB))
        assertEquals(640, s.usableRamMb(PhoneRamClass.PHONE_3GB))
        assertEquals(1, s.maxHeavyModels)
        assertEquals(90, s.idleUnloadSeconds)
        assertTrue(s.thermalBackoff)
        assertEquals(PcOffloadMode.OFF_UNTIL_PAIRED_THEN_BIG_JOBS, s.pcOffload)
        assertEquals(AutoReplyMode.DRAFT_FOR_APPROVAL, s.autoReply)
        assertEquals(120, s.hardDeadlineSeconds)
        assertEquals(900, s.soonDeadlineSeconds)
        assertEquals(7200, s.canWaitDeadlineSeconds)
        assertNull(s.baseModel)
    }

    @Test
    fun resetRestoresDefaults() {
        val b = SimulatedModelBroker()
        b.updateSettings(b.settings.copy(smsPriorityLock = false, idleUnloadSeconds = 5, interruptAllowList = setOf("x")))
        b.resetSettings()
        assertEquals(AdvancedModelSettings.defaults(), b.settings)
        assertEquals(AdvancedModelSettings.defaults(), b.settings.copy(headroomPercent = 50).reset())
    }

    @Test
    fun smsDuringHeavyJobRunsNextAndIsADraft() {
        val b = SimulatedModelBroker()
        b.submit(job("heavy", heavy = true, runMs = 60 * sec, deadline = DeadlineClass.CAN_WAIT))
        b.advanceTo(5 * sec)
        assertEquals("heavy", b.snapshot().runningJobId)
        assertEquals(1, b.snapshot().residentHeavyModels)
        b.submit(sms("sms1", at = 5 * sec))
        b.advanceTo(6 * sec)
        // Empty allow-list: the heavy job is not interrupted.
        assertEquals("heavy", b.snapshot().runningJobId)
        b.advanceTo(60 * sec)
        assertEquals("sms1", b.snapshot().runningJobId)
        b.advanceTo(70 * sec)
        val r = assertNotNull(b.result("sms1"))
        assertEquals(JobState.DONE, r.state)
        assertEquals(Placement.ON_PHONE, r.placement)
        assertTrue(r.needsApproval)
        assertFalse(r.sent)
        assertEquals(JobState.DONE, b.result("heavy")?.state)
        assertTrue(b.snapshot().residentHeavyModels <= 1)
    }

    @Test
    fun ramPressureStepsDownOrFallsBack() {
        val b = SimulatedModelBroker(phone = PhoneRamClass.PHONE_3GB)
        assertEquals(640, b.snapshot().usableRamMb)
        // Heavy job needs 500 + 400 = 900 MB, over 640: step down to the base model.
        b.submit(job("h", heavy = true, runMs = 5 * sec))
        b.advanceTo(0)
        assertEquals("h", b.snapshot().runningJobId)
        assertEquals(0, b.snapshot().residentHeavyModels)
        b.advanceTo(5 * sec)
        assertEquals(Quality.REDUCED, b.result("h")?.quality)

        // Phone reports very little free RAM: nothing fits, template fallback.
        val low = SimulatedModelBroker()
        low.setFreeRamMb(200)
        low.submit(sms("s"))
        low.advanceTo(0)
        val r = assertNotNull(low.result("s"))
        assertEquals(JobState.FALLBACK, r.state)
        assertEquals(Quality.TEMPLATE, r.quality)
        assertTrue(r.reason.contains("RAM"))
        assertFalse(low.snapshot().baseLoaded)

        // SMS under pressure keeps an on-phone answer with the base model when the base fits.
        val mid = SimulatedModelBroker()
        mid.setFreeRamMb(600)
        mid.submit(sms("s2", runMs = sec).copy(extraRamMb = 300))
        mid.advanceTo(sec)
        assertEquals(JobState.DONE, mid.result("s2")?.state)
        assertEquals(Quality.REDUCED, mid.result("s2")?.quality)
        assertEquals(Placement.ON_PHONE, mid.result("s2")?.placement)
    }

    @Test
    fun neverExceedsUsableBudgetDuringRun() {
        val b = SimulatedModelBroker()
        b.submit(job("h", heavy = true, runMs = 10 * sec))
        b.advanceTo(sec)
        val s = b.snapshot()
        assertTrue(s.usedRamMb <= s.usableRamMb, "used ${s.usedRamMb} > usable ${s.usableRamMb}")
        assertTrue(s.residentHeavyModels <= 1)
    }

    @Test
    fun thermalBackoffAndStepDown() {
        val b = SimulatedModelBroker()
        b.setThermal(ThermalLevel.HOT)
        b.submit(job("heavy", heavy = true, runMs = 5 * sec, deadline = DeadlineClass.SOON))
        b.advanceTo(sec)
        // Heavy general job is held while hot.
        assertNull(b.snapshot().runningJobId)
        b.submit(sms("sms", at = sec, runMs = 2 * sec))
        b.advanceTo(sec)
        assertEquals("sms", b.snapshot().runningJobId)
        b.advanceTo(3 * sec)
        assertEquals(Quality.REDUCED, b.result("sms")?.quality)
        // Still hot: heavy job waits until its deadline, then falls back.
        b.advanceTo(15 * min)
        assertEquals(JobState.FALLBACK, b.result("heavy")?.state)

        val warm = SimulatedModelBroker()
        warm.setThermal(ThermalLevel.HOT)
        warm.submit(job("heavy2", heavy = true, runMs = 5 * sec))
        warm.advanceTo(sec)
        warm.setThermal(ThermalLevel.NORMAL)
        warm.advanceTo(2 * sec)
        assertEquals("heavy2", warm.snapshot().runningJobId)

        val crit = SimulatedModelBroker()
        crit.setThermal(ThermalLevel.CRITICAL)
        crit.submit(sms("s"))
        crit.advanceTo(0)
        assertEquals(JobState.FALLBACK, crit.result("s")?.state)
        assertTrue(crit.result("s")!!.reason.contains("thermal"))
    }

    @Test
    fun backToBackDeadlinesRunEarliestFirst() {
        val b = SimulatedModelBroker()
        b.updateSettings(b.settings.copy(smsPriorityLock = false))
        b.submit(job("blocker", runMs = 10 * sec, deadline = DeadlineClass.HARD))
        b.advanceTo(0)
        b.submit(job("late", at = sec, deadline = DeadlineClass.CAN_WAIT, runMs = sec))
        b.submit(job("mid", at = sec, deadline = DeadlineClass.SOON, runMs = sec))
        b.submit(job("early", at = sec, deadline = DeadlineClass.HARD, runMs = sec))
        b.submit(job("sched", at = sec, deadline = DeadlineClass.SCHEDULED, scheduledFor = 30 * min, runMs = sec))
        b.advanceTo(10 * sec)
        assertEquals("early", b.snapshot().runningJobId)
        b.advanceTo(11 * sec)
        assertEquals("mid", b.snapshot().runningJobId)
        b.advanceTo(12 * sec)
        assertEquals("late", b.snapshot().runningJobId)
        b.advanceTo(13 * sec)
        // Scheduled job waits for its due time.
        assertNull(b.snapshot().runningJobId)
        assertNull(b.result("sched"))
        b.advanceTo(30 * min + sec)
        assertEquals(JobState.DONE, b.result("sched")?.state)
        for (id in listOf("early", "mid", "late", "sched")) assertEquals(JobState.DONE, b.result(id)?.state, id)
    }

    @Test
    fun taskSwitchMidReplySwapsAdapterAndKeepsBase() {
        val b = SimulatedModelBroker()
        b.submit(sms("s", runMs = 10 * sec))
        b.advanceTo(3 * sec)
        assertEquals("sms-reply", b.snapshot().activeAdapter)
        b.switchTask("s", "urgency")
        b.advanceTo(3 * sec)
        assertEquals("urgency", b.snapshot().activeAdapter)
        assertTrue(b.snapshot().baseLoaded)
        b.advanceTo(12 * sec)
        assertNull(b.result("s"))
        b.advanceTo(13 * sec)
        val r = assertNotNull(b.result("s"))
        assertEquals(JobState.DONE, r.state)
        assertEquals("urgency", r.adapter)
        assertTrue(r.reason.contains("adapter switch"))
        assertTrue(r.needsApproval)
        assertFalse(r.sent)
    }

    @Test
    fun watchdogTimeoutFallsBackAndFreesTheLane() {
        val b = SimulatedModelBroker()
        b.submit(sms("stuck", runMs = 10 * min).copy(watchdogMs = 30 * sec))
        b.advanceTo(0)
        b.submit(sms("next", at = sec, runMs = 2 * sec))
        b.advanceTo(30 * sec)
        val r = assertNotNull(b.result("stuck"))
        assertEquals(JobState.FALLBACK, r.state)
        assertTrue(r.reason.contains("watchdog"))
        assertEquals("next", b.snapshot().runningJobId)
        b.advanceTo(32 * sec)
        assertEquals(JobState.DONE, b.result("next")?.state)
    }

    @Test
    fun offloadUnavailableKeepsWorkOnPhoneAndSmsNeverOffloads() {
        val b = SimulatedModelBroker()
        // Not paired: big job stays on the phone.
        b.submit(job("big1", big = true, runMs = 5 * sec))
        b.advanceTo(5 * sec)
        assertEquals(Placement.ON_PHONE, b.result("big1")?.placement)

        // Paired but unavailable: still on the phone.
        b.setPc(paired = true, available = false)
        b.submit(job("big2", big = true, at = 6 * sec, runMs = 5 * sec))
        b.advanceTo(11 * sec)
        assertEquals(JobState.DONE, b.result("big2")?.state)
        assertEquals(Placement.ON_PHONE, b.result("big2")?.placement)

        // Paired and available: big general job goes to the PC, small job and SMS stay on the phone.
        b.setPc(paired = true, available = true)
        b.submit(job("big3", big = true, at = 12 * sec, runMs = 5 * sec))
        b.advanceTo(17 * sec)
        assertEquals(Placement.PC, b.result("big3")?.placement)
        b.submit(job("small", at = 18 * sec, runMs = sec))
        b.submit(sms("smsbig", at = 18 * sec, runMs = sec).copy(big = true))
        b.advanceTo(20 * sec)
        assertEquals(Placement.ON_PHONE, b.result("small")?.placement)
        assertEquals(Placement.ON_PHONE, b.result("smsbig")?.placement)
    }

    @Test
    fun emptyAllowListNeverInterrupts() {
        val b = SimulatedModelBroker()
        assertTrue(b.settings.interruptAllowList.isEmpty())
        b.submit(job("long", runMs = 60 * sec, deadline = DeadlineClass.CAN_WAIT))
        b.advanceTo(sec)
        b.submit(sms("sms", at = sec))
        b.submit(job("urgent", at = sec, deadline = DeadlineClass.HARD, requester = "victorsms", runMs = sec))
        b.advanceTo(2 * sec)
        assertEquals("long", b.snapshot().runningJobId)
        assertNull(b.result("long"))
        b.advanceTo(60 * sec)
        assertEquals(JobState.DONE, b.result("long")?.state)
        assertEquals("sms", b.snapshot().runningJobId)
    }

    @Test
    fun allowListedRequesterMayInterruptGeneralJobButNotSms() {
        val b = SimulatedModelBroker()
        b.updateSettings(b.settings.copy(interruptAllowList = setOf("owner-call")))
        b.submit(job("long", runMs = 60 * sec, deadline = DeadlineClass.CAN_WAIT))
        b.advanceTo(sec)
        b.submit(job("call", at = sec, requester = "owner-call", deadline = DeadlineClass.HARD, runMs = sec))
        b.advanceTo(sec)
        assertEquals(JobState.FALLBACK, b.result("long")?.state)
        assertEquals("call", b.snapshot().runningJobId)

        val s = SimulatedModelBroker()
        s.updateSettings(s.settings.copy(interruptAllowList = setOf("owner-call")))
        s.submit(sms("sms", runMs = 20 * sec))
        s.advanceTo(sec)
        s.submit(job("call", at = sec, requester = "owner-call", deadline = DeadlineClass.HARD, runMs = sec))
        s.advanceTo(2 * sec)
        assertEquals("sms", s.snapshot().runningJobId)
    }

    @Test
    fun priorityLockOffUsesEarliestDeadlineFirst() {
        val on = SimulatedModelBroker()
        on.submit(job("blocker", runMs = 10 * sec, deadline = DeadlineClass.CAN_WAIT))
        on.advanceTo(0)
        on.submit(job("general-hard", at = sec, deadline = DeadlineClass.HARD, runMs = sec))
        on.submit(sms("sms-soon", at = sec, deadline = DeadlineClass.SOON))
        on.advanceTo(10 * sec)
        assertEquals("sms-soon", on.snapshot().runningJobId)

        val off = SimulatedModelBroker()
        off.updateSettings(off.settings.copy(smsPriorityLock = false))
        off.submit(job("blocker", runMs = 10 * sec, deadline = DeadlineClass.CAN_WAIT))
        off.advanceTo(0)
        off.submit(job("general-hard", at = sec, deadline = DeadlineClass.HARD, runMs = sec))
        off.submit(sms("sms-soon", at = sec, deadline = DeadlineClass.SOON))
        off.advanceTo(10 * sec)
        assertEquals("general-hard", off.snapshot().runningJobId)
    }

    @Test
    fun idleUnloadAfter90Seconds() {
        val b = SimulatedModelBroker()
        b.submit(job("a", runMs = 5 * sec))
        b.advanceTo(5 * sec)
        assertTrue(b.snapshot().baseLoaded)
        b.advanceTo(5 * sec + 89 * sec)
        assertTrue(b.snapshot().baseLoaded)
        b.advanceTo(5 * sec + 90 * sec)
        assertFalse(b.snapshot().baseLoaded)
        assertNull(b.snapshot().activeAdapter)
    }

    @Test
    fun oneBaseModelWithAdapterHotSwapBetweenTasks() {
        val b = SimulatedModelBroker()
        b.submit(sms("s", runMs = sec))
        b.submit(job("u", task = "urgency", at = 0, runMs = sec))
        b.advanceTo(sec)
        b.advanceTo(2 * sec)
        assertEquals("urgency", b.result("u")?.adapter)
        assertEquals("sms-reply", b.result("s")?.adapter)
        assertTrue(b.events.any { it.contains("adapter swap sms-reply -> urgency") })
    }

    @Test
    fun nothingIsEverSent() {
        val b = SimulatedModelBroker()
        b.submit(sms("s", runMs = sec))
        b.setThermal(ThermalLevel.CRITICAL)
        b.submit(sms("s2", at = 0))
        b.advanceTo(5 * sec)
        for (id in listOf("s", "s2")) {
            val r = b.result(id)
            if (r != null) {
                assertFalse(r.sent)
                assertTrue(r.needsApproval)
            }
        }
    }
}

package ai.droidcommand.app.ui.models

import ai.droidcommand.fleet.worker.TrainingReceipt
import ai.droidcommand.fleet.worker.TrainingStatusTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NightSchoolPresentationTest {
    private val time: (Long) -> String = { "t$it" }
    private fun receipt(stage: TrainingReceipt.Stage, progress: TrainingReceipt.Progress? = null) =
        TrainingReceipt("synthetic-abc", 2, stage, progress)
    private fun text(v: TrainingStatusTracker.View, checking: Boolean = false) = NightSchoolPresentation.subtitle(NightSchoolUi(v, checking), time)

    @Test
    fun unpairedPhoneSaysWhatToDo() {
        val t = text(TrainingStatusTracker.View(null))
        assertTrue(t.contains("paired"), t)
        assertTrue(t.contains("Check"), t)
    }

    @Test
    fun checkingShowsProgress() = assertEquals("Checking your PC…", text(TrainingStatusTracker.View("p"), checking = true))

    @Test
    fun eachStageReadsPlainly() {
        assertEquals("Waiting for a training run.", NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.QUEUED)))
        assertEquals("Training is running (2 of 5).", NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.RUNNING, TrainingReceipt.Progress(2, 5))))
        assertEquals("Training is running.", NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.RUNNING)))
        assertTrue(NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.COMPLETED, TrainingReceipt.Progress(1, 1))).contains("stays off until it passes"))
        assertEquals("The training run failed.", NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.FAILED)))
        assertEquals("The training run was cancelled.", NightSchoolPresentation.stageText(receipt(TrainingReceipt.Stage.CANCELLED)))
    }

    @Test
    fun checkedTimeAndPcUpdateAreShown() {
        val t = text(TrainingStatusTracker.View("p", true, receipt(TrainingReceipt.Stage.QUEUED), null, 10, 7))
        assertEquals("Waiting for a training run.\nChecked t10, updated on the PC t7.", t)
    }

    @Test
    fun lostConnectionKeepsTheLastStatusLabeled() {
        val t = text(TrainingStatusTracker.View("p", true, receipt(TrainingReceipt.Stage.RUNNING), null, 10, 7, connectionLost = true))
        assertEquals("Training is running.\nCouldn't reach your PC. Last status from t10.", t)
        assertEquals("Couldn't reach your PC.", text(TrainingStatusTracker.View("p", connectionLost = true)))
    }

    @Test
    fun offAndEmptyAndUnreadable() {
        assertTrue(text(TrainingStatusTracker.View("p", false, null, null, 10, null)).startsWith("Your PC isn't sharing training status yet."))
        assertTrue(text(TrainingStatusTracker.View("p", true, null, "no_receipt_yet", 10, null)).startsWith("No training run on your PC yet."))
        assertTrue(text(TrainingStatusTracker.View("p", true, null, "invalid", 10, null)).startsWith("Your PC couldn't read its training status."))
    }

    @Test
    fun olderStatusIsExplained() {
        val t = text(TrainingStatusTracker.View("p", true, receipt(TrainingReceipt.Stage.RUNNING), null, 10, 7, keptOlder = true))
        assertTrue(t.endsWith("Your PC sent an older status, so the last one is kept."), t)
        assertFalse(t.contains("/"), "no paths in the text")
    }

    @Test
    fun demoRequiresAnExplicitCapabilityAndCurrentStatus() {
        val tracker = TrainingStatusTracker()
        val json = """{"version":1,"configured":true,"receipt":null,"read_ms":1}"""
        fun check(raw: String): NightSchoolUi {
            val reply = ai.droidcommand.fleet.worker.TrainingStatusReply.parse(raw.toByteArray())
            return NightSchoolUi(tracker.update("phone", reply, 10))
        }
        assertFalse(check(json).canControl)
        val ready = check(json.dropLast(1) + ""","demo":true}""")
        assertTrue(ready.canControl)
        assertFalse(ready.copy(uncertain = true).canControl)
        assertFalse(ready.copy(checking = true).canControl)
        assertFalse(ready.copy(view = ready.view.copy(keptOlder = true)).canControl)
        assertFalse(NightSchoolUi(tracker.connectionLost("phone")).canControl)
        assertFalse(check(json).canControl)
    }
}

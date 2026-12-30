package ai.droidcommand.app.ui.models

import ai.droidcommand.fleet.worker.TrainingReceipt
import ai.droidcommand.fleet.worker.TrainingStatusTracker

/** What the Night School row in the Training Center shows. */
data class NightSchoolUi(
    val view: TrainingStatusTracker.View = TrainingStatusTracker.View(null),
    val checking: Boolean = false,
    val uncertain: Boolean = false,
) {
    val canControl: Boolean
        get() = view.demo && view.pairing != null && !checking && !uncertain && !view.connectionLost && !view.keptOlder

    val activeId: String? get() = view.receipt?.takeUnless { it.stage.terminal }?.runId
}

/** Plain-language text for the Night School row. Pure, so it is unit-tested without a device. */
object NightSchoolPresentation {
    fun stageText(r: TrainingReceipt): String = when (r.stage) {
        TrainingReceipt.Stage.QUEUED -> "Waiting for a training run."
        TrainingReceipt.Stage.RUNNING -> "Training is running" + (r.progress?.let { " (${it.done} of ${it.total})." } ?: ".")
        TrainingReceipt.Stage.COMPLETED -> "The training run finished. Its model stays off until it passes its check on the PC."
        TrainingReceipt.Stage.FAILED -> "The training run failed."
        TrainingReceipt.Stage.CANCELLED -> "The training run was cancelled."
    }

    /** One or two short lines. [time] formats a millisecond timestamp in the phone's own clock style. */
    fun subtitle(ui: NightSchoolUi, time: (Long) -> String): String {
        val v = ui.view
        if (ui.uncertain) return "Command result unknown. Tap Check before trying again."
        if (ui.checking) return "Checking your PC…"
        if (v.pairing == null) return "Tap Check to see training on your PC. This phone needs to be paired with it under Settings, Fleet worker."
        val receipt = v.receipt
        val checkedMs = v.checkedMs
        val main = when {
            v.demo && receipt?.stage == TrainingReceipt.Stage.COMPLETED -> "CPU demo complete. Your model is unchanged."
            receipt != null -> stageText(receipt)
            v.connectionLost && checkedMs == null -> "Couldn't reach your PC."
            v.configured == false -> "Your PC isn't sharing training status yet."
            v.reason == "no_receipt_yet" -> "No training run on your PC yet."
            v.reason != null -> "Your PC couldn't read its training status."
            else -> "No training status yet."
        }
        val note = when {
            v.connectionLost && checkedMs != null -> "Couldn't reach your PC. Last status from ${time(checkedMs)}."
            v.keptOlder -> "Your PC sent an older status, so the last one is kept."
            checkedMs != null -> "Checked ${time(checkedMs)}" + (v.updatedMs?.let { ", updated on the PC ${time(it)}." } ?: ".")
            else -> null
        }
        return if (note == null) main else "$main\n$note"
    }
}

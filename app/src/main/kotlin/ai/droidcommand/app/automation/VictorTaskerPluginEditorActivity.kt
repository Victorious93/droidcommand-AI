package ai.droidcommand.app.automation

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import java.io.File

/**
 * Tasker/Locale edit-setting Activity. Selects a saved, manual-approval workflow.
 * It does not expose any terminal commands or credentials to Tasker.
 */
class VictorTaskerPluginEditorActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        if (intent?.action != VictorTaskerPluginProtocol.ACTION_EDIT) {
            finish()
            return
        }
        if (!VictorTaskerTaskerSettings.isEnabled(this)) {
            message("Tasker requests are disabled. Enable them in DroidCommand-AI → VictorTasker.")
            return
        }
        val workflows = runCatching {
            VictorTaskerWorkflowRegistry(File(filesDir, "automation")).load()
        }.getOrDefault(emptyList())
        if (workflows.isEmpty()) {
            message("Create a VictorTasker workflow in DroidCommand-AI before adding a Tasker action.")
            return
        }
        val previous = runCatching {
            intent.getBundleExtra(VictorTaskerPluginProtocol.EXTRA_BUNDLE)
                ?.getString(VictorTaskerPluginProtocol.WORKFLOW_ID)
        }.getOrNull()
        val selected = workflows.indexOfFirst { it.id == previous }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("VictorTasker · Review workflow")
            .setSingleChoiceItems(workflows.map { it.label }.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                val workflow = workflows[index]
                val bundle = Bundle().apply {
                    putString(VictorTaskerPluginProtocol.WORKFLOW_ID, workflow.id)
                }
                val result = Intent()
                    .putExtra(VictorTaskerPluginProtocol.EXTRA_BUNDLE, bundle)
                    .putExtra(VictorTaskerPluginProtocol.EXTRA_BLURB, "Review: " + workflow.label)
                setResult(RESULT_OK, result)
                finish()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun message(value: String) {
        AlertDialog.Builder(this)
            .setTitle("VictorTasker")
            .setMessage(value)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}

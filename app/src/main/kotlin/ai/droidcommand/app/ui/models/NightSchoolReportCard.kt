package ai.droidcommand.app.ui.models

import ai.droidcommand.app.ui.components.DroidCard
import ai.droidcommand.app.ui.components.DroidNote
import ai.droidcommand.app.ui.components.SectionLabel
import ai.droidcommand.app.ui.theme.DroidSecondaryButton
import ai.droidcommand.app.ui.theme.DroidTextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NightSchoolReportCard() {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<NightSchoolSnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var index by remember { mutableStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            report = null
            index = 0
            busy = true
            failed = false
            scope.launch {
                try {
                    report = withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        checkNotNull(resolver.openInputStream(uri)).use { NightSchoolSnapshot.read(it) }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }
    }
    SectionLabel("Night School · Saved report")
    DroidCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DroidNote("Open a saved PC status file to compare adapter results. This snapshot may be out of date or come from another PC.")
            DroidSecondaryButton(
                onClick = { picker.launch(arrayOf("application/json", "text/plain")) },
                enabled = !busy,
            ) { Text(if (busy) "Reading…" else "Open status report") }
            if (failed) {
                Text("Could not read this report. Choose a Night School status JSON up to 64 KB with at most 200 versions.")
            }
            report?.let { snapshot ->
                Text("Active at export: " + (snapshot.active ?: "No adapter"))
                val versions = snapshot.versions
                val row = versions.getOrNull(index)
                if (row == null) {
                    Text("No completed candidates in this report.")
                } else {
                    Text("Version ${index + 1} of ${versions.size} · newest first", style = MaterialTheme.typography.titleSmall)
                    Text(row.id)
                    Text("${row.train} training pairs · ${row.exam} exam pairs")
                    Text("Exam loss  ·  Base ${row.baseLoss}  ·  Adapter ${row.adapterLoss}")
                    DroidNote("Lower loss means better prediction of the exam replies. Compare each adapter with its own base. This does not measure personality as a percentage.")
                    if (index > 0) DroidTextButton(onClick = { index-- }) { Text("Newer version") }
                    if (index < versions.lastIndex) DroidTextButton(onClick = { index++ }) { Text("Older version") }
                }
                DroidTextButton(onClick = { report = null }) { Text("Clear report") }
            }
        }
    }
}

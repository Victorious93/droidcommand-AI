package ai.droidcommand.app.ui.status

import ai.droidcommand.app.checkins.CheckInRuntime
import ai.droidcommand.app.localshare.LocalShareController
import ai.droidcommand.app.quickcommands.QuickCommandRuntime
import ai.droidcommand.app.settingsbackup.SettingsBackupApplier
import ai.droidcommand.app.settingsbackup.SettingsBackupApply
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.SettingsBackup
import ai.droidcommand.localapi.LocalShareSettingsStore
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class SettingsBackupUi(
    val status: String? = null,
    val error: String? = null,
    val confirmRestore: Boolean = false,
    val busy: Boolean = false,
)

@HiltViewModel
class SettingsBackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    capabilities: AssistantCapabilitySettingsStore,
    localShare: LocalShareSettingsStore,
    private val shareController: LocalShareController,
    private val checkIns: CheckInRuntime,
    private val quickCommands: QuickCommandRuntime,
) : ViewModel() {
    private val applier = SettingsBackupApplier(capabilities, localShare)
    private val mutable = MutableStateFlow(SettingsBackupUi())
    val state: StateFlow<SettingsBackupUi> = mutable.asStateFlow()
    private var pendingExport: String? = null

    fun requestRestore() {
        mutable.update { it.copy(confirmRestore = true, error = null) }
    }

    fun cancelRestore() {
        mutable.update { it.copy(confirmRestore = false) }
    }

    fun prepareExport(): String? {
        mutable.update { it.copy(error = null, status = null) }
        return when (val exported = applier.export()) {
            is SettingsBackup.Export.Rejected -> {
                mutable.update { it.copy(error = exported.reason, status = null) }
                null
            }
            is SettingsBackup.Export.Ready -> {
                pendingExport = exported.text
                SettingsBackup.SUGGESTED_FILE_NAME
            }
        }
    }

    fun writeExport(uri: Uri?) {
        val text = pendingExport
        pendingExport = null
        if (uri == null || text == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(text.toByteArray(Charsets.UTF_8))
                } != null
            }.getOrDefault(false)
            mutable.update {
                it.copy(
                    status = if (ok) {
                        "Settings backup saved. It has no keys, tokens or passwords."
                    } else {
                        null
                    },
                    error = if (ok) null else "The settings backup could not be saved.",
                )
            }
        }
    }

    fun restoreFromUri(uri: Uri?) {
        mutable.update { it.copy(confirmRestore = false) }
        if (uri == null) return
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(busy = true, error = null, status = null) }
            val text = runCatching { readBounded(uri, SettingsBackup.MAX_BYTES.toLong()) }.fold(
                onSuccess = { bytes -> String(bytes, Charsets.UTF_8) },
                onFailure = { error ->
                    mutable.update {
                        it.copy(
                            busy = false,
                            error = error.message ?: "That file could not be read, so nothing was restored.",
                        )
                    }
                    return@launch
                },
            )
            when (val result = applier.restore(text)) {
                is SettingsBackupApply.Rejected -> mutable.update {
                    it.copy(busy = false, error = result.reason, status = null)
                }
                is SettingsBackupApply.Applied -> {
                    runCatching { shareController.stopServing() }
                    runCatching { shareController.refresh() }
                    runCatching { checkIns.applyMaster(false) }
                    runCatching { quickCommands.applyMaster(false) }
                    mutable.update {
                        it.copy(busy = false, error = null, status = result.summary)
                    }
                }
            }
        }
    }

    private fun readBounded(uri: Uri, max: Long): ByteArray {
        val declared = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()
        if (declared != null && declared > max) {
            error("That file is larger than ${max / 1024} KB, so it was not restored.")
        }
        val stream = context.contentResolver.openInputStream(uri)
            ?: error("That file could not be opened, so nothing was restored.")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > max) {
                    error("That file is larger than ${max / 1024} KB, so it was not restored.")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}

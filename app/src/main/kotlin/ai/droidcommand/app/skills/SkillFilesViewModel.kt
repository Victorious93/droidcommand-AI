package ai.droidcommand.app.skills

import ai.droidcommand.config.AssistantCapability
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.skills.DiscoveredSkill
import ai.droidcommand.skills.FileSkillStateStore
import ai.droidcommand.skills.SkillBindResult
import ai.droidcommand.skills.SkillDiscovery
import ai.droidcommand.skills.SkillParameter
import ai.droidcommand.skills.SkillParameterBinder
import ai.droidcommand.skills.SkillRegistry
import ai.droidcommand.skills.importing.SkillCommitAction
import ai.droidcommand.skills.importing.SkillCommitResult
import ai.droidcommand.skills.importing.SkillExportResult
import ai.droidcommand.skills.importing.SkillImportFile
import ai.droidcommand.skills.importing.SkillImportGate
import ai.droidcommand.skills.importing.SkillImportLimits
import ai.droidcommand.skills.importing.SkillImportPreview
import ai.droidcommand.skills.importing.SkillImportResult
import ai.droidcommand.skills.importing.SkillImportSource
import ai.droidcommand.skills.importing.SkillPackageImporter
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
import java.nio.file.Files
import java.nio.file.Path
import javax.inject.Inject

data class SkillFileRow(
    val name: String,
    val description: String,
    val enabled: Boolean,
    val declaredTools: List<String>,
    val parameters: List<SkillParameter>,
    val values: Map<String, String>,
    val missingRequired: List<String>,
    val sourcePath: String,
)

data class SkillImportFileRow(
    val path: String,
    val flagged: Boolean,
    val flagReason: String?,
)

data class SkillImportPreviewUi(
    val name: String,
    val description: String,
    val body: String,
    val files: List<SkillImportFileRow>,
    val warnings: List<String>,
    val nameConflict: Boolean,
    val sourceLabel: String,
)

data class SkillExportRequest(
    val suggestedName: String,
    val mimeType: String,
)

data class SkillFilesUi(
    val skills: List<SkillFileRow> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val folderHint: String? = null,
    val importVisible: Boolean = false,
    val preview: SkillImportPreviewUi? = null,
    val pendingDelete: String? = null,
    val renameDraft: String = "",
    val exportRequest: SkillExportRequest? = null,
)

@HiltViewModel
class SkillFilesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val capabilities: AssistantCapabilitySettingsStore,
) : ViewModel() {
    private val filesDir: Path = context.filesDir.toPath()
    private val skillsDir: Path = SkillFilesLocations.skillsDir(filesDir)
    private val stateFile: Path = SkillFilesLocations.stateFile(filesDir)
    private val valuesFile: Path = SkillFilesLocations.valuesFile(filesDir)
    private val stateStore = FileSkillStateStore(stateFile)
    private val discovery = SkillDiscovery()
    private val binder = SkillParameterBinder()
    private val importer = SkillPackageImporter()
    private val paramValues = linkedMapOf<String, MutableMap<String, String>>()
    private var registry = SkillRegistry()
    private var pendingPreview: SkillImportPreview? = null
    private var pendingExportBytes: ByteArray? = null

    private val mutable = MutableStateFlow(SkillFilesUi())
    val state: StateFlow<SkillFilesUi> = mutable.asStateFlow()

    init {
        Files.createDirectories(skillsDir)
        paramValues.putAll(SkillParameterValues.load(valuesFile).mapValues { it.value.toMutableMap() })
        refresh()
    }

    fun refresh() {
        val importVisible = SkillImportGate.importVisible(capabilities.load().skillFileImportEnabled)
        if (!capabilities.load().isEnabled(AssistantCapability.SKILL_SCRIPTS)) {
            mutable.update {
                it.copy(
                    skills = emptyList(),
                    error = "Skill files are off. Turn them on under Advanced → Built-in features.",
                    status = null,
                    folderHint = skillsDir.toAbsolutePath().toString(),
                    importVisible = importVisible,
                    busy = false,
                )
            }
            return
        }
        mutable.update { it.copy(busy = true, error = null, importVisible = importVisible) }
        runCatching {
            val report = discovery.discover(skillsDir)
            val next = SkillRegistry()
            report.discovered.forEach { discovered -> next.install(discovered.manifest) }
            next.applyEnabledState(stateStore.load())
            registry = next
            report.discovered.map { toRow(it, next) } to report.failures.size
        }.fold(
            onSuccess = { (rows, failureCount) ->
                mutable.update {
                    it.copy(
                        skills = rows.sortedBy { row -> row.name.lowercase() },
                        busy = false,
                        status = buildString {
                            append(if (rows.isEmpty()) "No skill files found." else "Found ${rows.size} skill file(s).")
                            if (failureCount > 0) append(" $failureCount file(s) could not be read.")
                        },
                        folderHint = skillsDir.toAbsolutePath().toString(),
                        importVisible = importVisible,
                    )
                }
            },
            onFailure = { e ->
                mutable.update {
                    it.copy(
                        busy = false,
                        error = e.message ?: e.javaClass.simpleName,
                        folderHint = skillsDir.toAbsolutePath().toString(),
                        importVisible = importVisible,
                    )
                }
            },
        )
    }

    fun setEnabled(name: String, enabled: Boolean) {
        if (enabled) registry.enable(name) else registry.disable(name)
        stateStore.save(registry.enabledStateByName())
        mutable.update { ui ->
            ui.copy(
                skills = ui.skills.map { if (it.name == name) it.copy(enabled = enabled) else it },
                status = if (enabled) "On: $name" else "Off: $name",
            )
        }
    }

    fun saveParameters(name: String, values: Map<String, String>) {
        paramValues[name] = values.toMutableMap()
        persistParamValues()
        mutable.update { ui ->
            ui.copy(
                skills = ui.skills.map { row ->
                    if (row.name != name) {
                        row
                    } else {
                        row.copy(values = values, missingRequired = missingRequired(row.parameters, values))
                    }
                },
                status = "Saved settings for $name.",
            )
        }
        registry.get(name)?.let { installed ->
            when (val bound = binder.bind(installed.manifest) { key -> paramValues[name]?.get(key) }) {
                is SkillBindResult.Bound -> Unit
                is SkillBindResult.MissingRequired -> mutable.update { ui ->
                    ui.copy(
                        status = "Saved settings for $name, but still missing: ${bound.missing.joinToString(", ")}.",
                    )
                }
            }
        }
    }

    fun openSkillsFolder() {
        mutable.update {
            it.copy(
                folderHint = skillsDir.toAbsolutePath().toString(),
                status = "Skills folder: ${skillsDir.toAbsolutePath()}",
            )
        }
    }

    fun importFromUri(uri: Uri) {
        if (!SkillImportGate.importVisible(capabilities.load().skillFileImportEnabled)) {
            mutable.update {
                it.copy(error = "Skill file import is off. Turn it on under Advanced → Built-in features.", preview = null)
            }
            return
        }
        mutable.update { it.copy(busy = true, error = null, status = "Reading file…") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val name = displayName(uri)
                val bytes = readBounded(uri, SkillImportLimits.DEFAULT.maxTotalBytes)
                importer.preview(
                    bytes = bytes,
                    fileName = name,
                    existingNames = existingSkillNames(),
                    importEnabled = true,
                )
            }
            mutable.update { ui ->
                result.fold(
                    onSuccess = { parsed ->
                        when (parsed) {
                            is SkillImportResult.Ready -> {
                                pendingPreview = parsed.preview
                                ui.copy(
                                    busy = false,
                                    preview = toPreviewUi(parsed.preview),
                                    renameDraft = parsed.preview.manifest.name + "-2",
                                    error = null,
                                    status = "Review this skill, then tap Add skill. Nothing is stored until you do.",
                                )
                            }
                            is SkillImportResult.Failure -> {
                                pendingPreview = null
                                ui.copy(busy = false, preview = null, error = parsed.reason, status = null)
                            }
                        }
                    },
                    onFailure = { e ->
                        pendingPreview = null
                        ui.copy(busy = false, preview = null, error = e.message ?: e.javaClass.simpleName, status = null)
                    },
                )
            }
        }
    }

    fun cancelPreview() {
        pendingPreview = null
        mutable.update { it.copy(preview = null, status = null, error = null) }
    }

    fun setRenameDraft(value: String) {
        mutable.update { it.copy(renameDraft = value) }
    }

    fun addSkill() {
        addSkill(SkillCommitAction.Create)
    }

    fun addSkillReplacing() {
        addSkill(SkillCommitAction.Replace)
    }

    fun addSkillRenamed() {
        addSkill(SkillCommitAction.Rename(mutable.value.renameDraft))
    }

    private fun addSkill(action: SkillCommitAction) {
        val preview = pendingPreview
        if (preview == null) {
            mutable.update { it.copy(error = "Nothing to add. Pick a file first.") }
            return
        }
        if (!SkillImportGate.importVisible(capabilities.load().skillFileImportEnabled)) {
            mutable.update { it.copy(error = "Skill file import is off. Turn it on under Advanced → Built-in features.") }
            return
        }
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = importer.commit(
                preview = preview,
                skillsRoot = skillsDir,
                action = action,
                importEnabled = true,
            )
            when (result) {
                is SkillCommitResult.Written -> {
                    pendingPreview = null
                    if (action is SkillCommitAction.Replace) {
                        registry.disable(result.folderName)
                        stateStore.save(registry.enabledStateByName())
                    }
                    mutable.update {
                        it.copy(busy = false, preview = null, status = "Added ${result.folderName}. It is off until you turn it on.")
                    }
                    refresh()
                }
                is SkillCommitResult.Failure -> {
                    mutable.update { it.copy(busy = false, error = result.reason) }
                }
            }
        }
    }

    fun requestDelete(name: String) {
        mutable.update { it.copy(pendingDelete = name) }
    }

    fun cancelDelete() {
        mutable.update { it.copy(pendingDelete = null) }
    }

    fun confirmDelete() {
        val name = mutable.value.pendingDelete ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val removed = importer.deleteSkillFolder(skillsDir, name)
            if (removed) {
                registry.uninstall(name)
                paramValues.remove(name)
                persistParamValues()
                stateStore.save(registry.enabledStateByName())
            }
            mutable.update {
                it.copy(
                    pendingDelete = null,
                    status = if (removed) "Deleted $name." else "Could not delete $name.",
                    error = if (removed) null else "Could not delete $name.",
                )
            }
            refresh()
        }
    }

    fun requestExport(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            when (val result = importer.export(skillsDir.resolve(name))) {
                is SkillExportResult.Markdown -> {
                    pendingExportBytes = result.utf8
                    mutable.update {
                        it.copy(exportRequest = SkillExportRequest(result.fileName, "text/markdown"), error = null)
                    }
                }
                is SkillExportResult.Zip -> {
                    pendingExportBytes = result.bytes
                    mutable.update {
                        it.copy(exportRequest = SkillExportRequest(result.fileName, "application/zip"), error = null)
                    }
                }
                is SkillExportResult.Failure -> {
                    pendingExportBytes = null
                    mutable.update { it.copy(error = result.reason, exportRequest = null) }
                }
            }
        }
    }

    fun consumeExportRequest() {
        mutable.update { it.copy(exportRequest = null) }
    }

    fun writeExport(uri: Uri) {
        val bytes = pendingExportBytes ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
            }.getOrDefault(false)
            pendingExportBytes = null
            mutable.update {
                it.copy(
                    status = if (ok) "Exported the skill file." else "Could not write the exported file.",
                    error = if (ok) null else "Could not write the exported file.",
                )
            }
        }
    }

    private fun existingSkillNames(): Set<String> {
        if (!Files.isDirectory(skillsDir)) return emptySet()
        return discovery.discover(skillsDir).discovered.map { it.manifest.name }.toSet()
    }

    private fun toPreviewUi(preview: SkillImportPreview): SkillImportPreviewUi =
        SkillImportPreviewUi(
            name = preview.manifest.name,
            description = preview.manifest.description,
            body = preview.manifest.instructions,
            files = preview.files.map { it.toRow() },
            warnings = preview.warnings,
            nameConflict = preview.nameConflict,
            sourceLabel = if (preview.source == SkillImportSource.ZIP) "Zip folder" else "Markdown file",
        )

    private fun SkillImportFile.toRow(): SkillImportFileRow =
        SkillImportFileRow(path = relativePath, flagged = flagged, flagReason = flagReason)

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment ?: "skill"

    private fun readBounded(uri: Uri, max: Long): ByteArray {
        val declared = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()
        if (declared != null && declared > max) {
            error("This file is larger than $max bytes.")
        }
        val stream = context.contentResolver.openInputStream(uri) ?: error("The file could not be opened.")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > max) error("This file is larger than $max bytes.")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun toRow(discovered: DiscoveredSkill, reg: SkillRegistry): SkillFileRow {
        val manifest = discovered.manifest
        val values = paramValues[manifest.name].orEmpty()
        return SkillFileRow(
            name = manifest.name,
            description = manifest.description,
            enabled = reg.get(manifest.name)?.enabled == true,
            declaredTools = manifest.declaredTools,
            parameters = manifest.parameters,
            values = values,
            missingRequired = missingRequired(manifest.parameters, values),
            sourcePath = discovered.sourcePath,
        )
    }

    private fun missingRequired(parameters: List<SkillParameter>, values: Map<String, String>): List<String> =
        parameters
            .filter { it.required && values[it.name].isNullOrBlank() && it.default.isNullOrBlank() }
            .map { it.name }

    private fun persistParamValues() {
        runCatching { SkillParameterValues.save(valuesFile, paramValues) }
    }
}

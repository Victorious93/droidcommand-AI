package ai.droidcommand.app.ui.models

import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.ImportOutcome
import ai.droidcommand.app.localmodels.ImportedModel
import ai.droidcommand.app.localmodels.LocalModelImporter
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.localmodels.download.EnqueueResult
import ai.droidcommand.app.localmodels.download.ModelDownloadScheduler
import ai.droidcommand.app.localmodels.download.ModelDownloadState
import ai.droidcommand.app.ui.pchost.PcHostChoice
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.llm.litert.LiteRtFileName
import ai.droidcommand.llm.litert.LiteRtImportOutcome
import ai.droidcommand.llm.litert.LiteRtModelRecord
import ai.droidcommand.llm.local.ChatModelCatalog
import ai.droidcommand.llm.local.ChatModelCatalogEntry
import ai.droidcommand.llm.local.GgufFileName
import ai.droidcommand.llm.local.HttpsHuggingFaceHttp
import ai.droidcommand.llm.local.HuggingFaceFilesResult
import ai.droidcommand.llm.local.HuggingFaceGgufClient
import ai.droidcommand.llm.local.HuggingFaceGgufFile
import ai.droidcommand.llm.local.HuggingFaceRepoHit
import ai.droidcommand.llm.local.HuggingFaceSearchResult
import ai.droidcommand.llm.local.InferenceException
import ai.droidcommand.llm.local.ModelMetadata
import ai.droidcommand.llm.local.RamFit
import ai.droidcommand.llm.local.RamFitAssessment
import ai.droidcommand.llm.local.RamFitVerdict
import ai.droidcommand.llm.local.ScannedGguf
import ai.droidcommand.llm.local.WarmBenchmarkSample
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.system.Os
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class CatalogRow(
    val entry: ChatModelCatalogEntry,
    val fit: RamFitAssessment,
    val installed: Boolean,
    val download: ModelDownloadState,
)

data class HubFileRow(
    val file: HuggingFaceGgufFile,
    val fit: RamFitAssessment,
    val installed: Boolean,
    val installedId: String? = null,
    val download: ModelDownloadState = ModelDownloadState.Idle,
)

data class ModelBenchmarkUi(
    val modelId: String? = null,
    val running: Boolean = false,
    val stopping: Boolean = false,
    val sample: WarmBenchmarkSample? = null,
    val notice: String? = null,
)

data class ModelsUiState(
    val installed: List<ImportedModel> = emptyList(),
    val activeId: String? = null,
    val catalog: List<CatalogRow> = emptyList(),
    val scanned: List<ScannedGguf> = emptyList(),
    val scanMessage: String? = null,
    val nativeProblem: String? = null,
    val status: String? = null,
    val importing: Boolean = false,
    val searching: Boolean = false,
    val searchQuery: String = "",
    val searchHits: List<HuggingFaceRepoHit> = emptyList(),
    val searchError: String? = null,
    /** The query the shown results are for; null until a search has finished. Lets the screen tell "no results" from "never searched". */
    val searchedQuery: String? = null,
    val hubFiles: List<HubFileRow> = emptyList(),
    val hubRepo: String? = null,
    /** This phone's total and currently free RAM, so a "Tight" label can be read against real numbers. */
    val ramTotalBytes: Long? = null,
    val ramFreeBytes: Long? = null,
    val allFilesAccess: Boolean = false,
    val explainAllFiles: Boolean = false,
    val confirmDeleteId: String? = null,
    val benchmark: ModelBenchmarkUi = ModelBenchmarkUi(),
    val liteRtInstalled: List<LiteRtModelRecord> = emptyList(),
    val fasterEngineEnabled: Boolean = false,
)

@HiltViewModel
class ModelsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: LocalModelRuntime,
    private val liteRtRuntime: LiteRtModelRuntime,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val downloads: ModelDownloadScheduler,
    private val vault: EncryptedSecretsVault,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("chat_prefs", Context.MODE_PRIVATE)
    private val hub = HuggingFaceGgufClient(HttpsHuggingFaceHttp()) {
        vault.getSecret(HuggingFaceGgufClient.SECRET_ID)?.takeIf { it.isNotBlank() }
    }
    private val mutableState = MutableStateFlow(ModelsUiState())
    val state: StateFlow<ModelsUiState> = mutableState.asStateFlow()
    private val downloadJobs = mutableMapOf<String, Job>()
    private var benchmarkJob: Job? = null

    /** The Hugging Face files shown so far, by their download id, so Stop and Cancel can find the model they belong to. */
    private val hubMeta = ConcurrentHashMap<String, ModelMetadata>()

    @Volatile private var importCancelled = AtomicBoolean(false)

    init {
        refresh(scan = true)
        ChatModelCatalog.entries.forEach { watchDownload(it) }
    }

    fun refresh(scan: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val installed = runtime.list()
            val liteRt = liteRtRuntime.list()
            val faster = capabilities.load().fasterEngineEnabled
            val active = prefs.getString(KEY_LOCAL_MODEL, null)?.takeIf { id ->
                installed.any { it.id == id } || liteRt.any { it.id == id }
            }
            val snap = runtime.resources.memory?.snapshot()
            val previousDownloads = mutableState.value.catalog.associate { it.entry.metadata.id to it.download }
            val catalog = ChatModelCatalog.all.map { entry ->
                val size = entry.metadata.sizeBytes ?: 0L
                CatalogRow(
                    entry = entry,
                    fit = ram(size, entry.metadata.contextTokens, snap),
                    installed = installed.any { it.id == entry.metadata.id },
                    download = previousDownloads[entry.metadata.id] ?: ModelDownloadState.Idle,
                )
            }
            val native = runtime.nativeLibraryProblem()
            val allFiles = hasAllFilesAccess()
            val scanned = if (scan && allFiles) runtime.scanStorage() else emptyList()
            mutableState.update {
                it.copy(
                    installed = installed,
                    liteRtInstalled = liteRt,
                    fasterEngineEnabled = faster,
                    activeId = active,
                    catalog = catalog,
                    scanned = scanned,
                    scanMessage = scanStatus(allFiles, scanned.size),
                    nativeProblem = native,
                    allFilesAccess = allFiles,
                    ramTotalBytes = snap?.totalBytes ?: deviceTotal(),
                    ramFreeBytes = snap?.availableBytes ?: deviceAvailable(),
                )
            }
            catalog.forEach { watchDownload(it.entry.metadata) }
        }
    }

    fun setSearchQuery(query: String) = mutableState.update { it.copy(searchQuery = query) }

    /** Newest search wins: a slow answer to an older search, or to one the owner cleared, is dropped. */
    @Volatile private var searchSeq = 0

    fun search() {
        val q = ModelsPresentation.searchable(mutableState.value.searchQuery) ?: return
        val seq = ++searchSeq
        mutableState.update { it.copy(searching = true, searchError = null, hubFiles = emptyList(), hubRepo = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = hub.search(q)
            mutableState.update { ui ->
                if (seq != searchSeq) {
                    ui
                } else {
                    when (result) {
                        // An empty list is a normal answer, not an error: the screen explains it from searchedQuery.
                        is HuggingFaceSearchResult.Repos -> ui.copy(searching = false, searchHits = result.hits, searchedQuery = q, searchError = null)
                        is HuggingFaceSearchResult.Failed -> ui.copy(searching = false, searchHits = emptyList(), searchedQuery = null, searchError = result.reason)
                    }
                }
            }
        }
    }

    /** Fills the box with a suggested term and searches it. */
    fun searchFor(term: String) {
        mutableState.update { it.copy(searchQuery = term) }
        search()
    }

    /** Empties the box and the results, and drops any search still in flight. */
    fun clearSearch() {
        searchSeq++
        mutableState.update {
            it.copy(searchQuery = "", searching = false, searchHits = emptyList(), searchedQuery = null, searchError = null, hubRepo = null, hubFiles = emptyList())
        }
    }

    /** Back from one repo's files to the results list. */
    fun closeRepo() {
        mutableState.update { it.copy(hubRepo = null, hubFiles = emptyList(), searching = false, searchError = null) }
    }

    fun dismissStatus() = mutableState.update { it.copy(status = null) }

    fun openRepo(repoId: String) {
        mutableState.update { it.copy(searching = true, searchError = null, hubRepo = repoId, hubFiles = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val snap = runtime.resources.memory?.snapshot()
            val installed = runtime.list()
            val result = hub.listGgufFiles(repoId)
            mutableState.update { ui ->
                // The owner went back, or opened another repo, while this was loading: this answer is stale.
                if (ui.hubRepo != repoId) return@update ui
                when (result) {
                    is HuggingFaceFilesResult.Files -> ui.copy(
                        searching = false,
                        hubFiles = result.files.map { file ->
                            val match = installed.firstOrNull { model -> model.metadata.sha256 == file.sha256 }
                            // A partial file kept by an earlier Stop (or session) shows as Stopped, with Resume and Cancel.
                            val kept = if (match == null) hubMetadata(file)?.let(runtime::partialBytes) ?: 0L else 0L
                            HubFileRow(
                                file = file,
                                fit = ram(file.sizeBytes, DEFAULT_CONTEXT, snap),
                                installed = match != null,
                                installedId = match?.id,
                                download = if (kept > 0L) ModelDownloadState.Stopped(kept) else ModelDownloadState.Idle,
                            )
                        },
                    )
                    is HuggingFaceFilesResult.Failed -> ui.copy(searching = false, hubFiles = emptyList(), searchError = result.reason)
                }
            }
        }
    }

    fun downloadCatalog(id: String) {
        enqueue(ChatModelCatalog.find(id) ?: return)
    }

    fun downloadHub(file: HuggingFaceGgufFile) {
        val meta = hubMetadata(file)
        if (meta == null) {
            mutableState.update { it.copy(status = "Hugging Face did not publish a SHA-256 for this file, so it cannot be downloaded here. Import it from storage instead.") }
            return
        }
        enqueue(meta)
    }

    /** Stop: ends the transfer and keeps what is downloaded; Download / Resume continues from it. */
    fun stopDownload(id: String) = downloads.stop(id)

    /** Cancel: ends the transfer and deletes what was downloaded. */
    fun cancelDownload(id: String) {
        val meta = ChatModelCatalog.find(id) ?: hubMeta[id] ?: return
        downloads.cancel(meta)
    }

    private fun hubMetadata(file: HuggingFaceGgufFile): ModelMetadata? =
        file.toMetadata(
            id = hubId(file),
            displayName = GgufFileName.displayLabel(file.fileName),
            contextTokens = DEFAULT_CONTEXT,
        )?.also { hubMeta[it.id] = it }

    fun importUri(uri: Uri) {
        if (mutableState.value.importing) return
        val cancel = AtomicBoolean(false)
        importCancelled = cancel
        mutableState.update { it.copy(importing = true, status = "Importing…") }
        viewModelScope.launch(Dispatchers.IO) {
            // Anything unexpected (a provider that throws on open, a revoked grant) ends as a message, not a stuck "Copying…".
            val display = displayName(uri)
            val liteRtName = LiteRtFileName.resolve(display, uri.lastPathSegment, uri.toString())
            if (liteRtName != null) {
                val outcome = runCatching {
                    takePersistable(uri)
                    val size = sizeOf(uri)
                    val stream = context.contentResolver.openInputStream(uri) ?: error("The file could not be opened.")
                    stream.use { liteRtRuntime.importModel(liteRtName, it, size, cancelled = cancel::get) }
                }.getOrElse { LiteRtImportOutcome.Failed("The import was interrupted (${it.message ?: it.javaClass.simpleName}). Nothing was kept. Pick the file again.") }
                applyLiteRtImport(outcome)
                return@launch
            }
            val outcome = runCatching {
                takePersistable(uri)
                val name = GgufFileName.resolve(display, uri.lastPathSegment, uri.toString())
                    ?: (display ?: "model.gguf")
                val size = sizeOf(uri)
                copyOrOpen(uri, name, size, cancel)
            }.getOrElse { ImportOutcome.Failed("The import was interrupted (${it.message ?: it.javaClass.simpleName}). Nothing was kept. Pick the file again.") }
            applyImport(outcome)
        }
    }

    /** Stops a running import. The partial copy is deleted; nothing is registered. */
    fun cancelImport() = importCancelled.set(true)

    fun importScanned(path: String) {
        if (mutableState.value.importing) return
        mutableState.update { it.copy(importing = true, status = "Importing…") }
        viewModelScope.launch(Dispatchers.IO) {
            applyImport(runtime.importExisting(File(path)))
        }
    }

    fun select(id: String) {
        if (mutableState.value.activeId != id) stopBenchmark()
        selectForChat(id)
        mutableState.update {
            val benchmark = it.benchmark.takeIf { test -> test.running || test.modelId == id } ?: ModelBenchmarkUi()
            it.copy(activeId = id, status = "Selected. Chat will run this model on the device.", benchmark = benchmark)
        }
    }

    fun benchmarkSelected() {
        val current = mutableState.value
        val id = current.activeId ?: return
        if (current.benchmark.running || current.nativeProblem != null || current.installed.none { it.id == id }) return
        mutableState.update { it.copy(benchmark = ModelBenchmarkUi(modelId = id, running = true)) }
        benchmarkJob = viewModelScope.launch {
            var result = ModelBenchmarkUi()
            try {
                val sample = withContext(Dispatchers.IO) {
                    // Never create a provider or load a model for this test.
                    runtime.resources.pool?.benchmarkWarm(id, cancelled = { !isActive })
                }
                result = ModelBenchmarkUi(
                    modelId = id,
                    sample = sample,
                    notice = if (sample == null) "No sample. Get a reply from this model in on-device Chat, then try again." else null,
                )
            } catch (_: InferenceException) {
                result = ModelBenchmarkUi(modelId = id, notice = "This test couldn't finish on the loaded model.")
            } finally {
                val finished = result
                val show = isActive
                mutableState.update { it.copy(benchmark = if (show && it.activeId == id) finished else ModelBenchmarkUi()) }
            }
        }
    }

    fun stopBenchmark() {
        if (!mutableState.value.benchmark.running) return
        mutableState.update { it.copy(benchmark = it.benchmark.copy(stopping = true)) }
        benchmarkJob?.cancel()
    }

    fun askDelete(id: String) = mutableState.update { it.copy(confirmDeleteId = id) }

    fun dismissDelete() = mutableState.update { it.copy(confirmDeleteId = null) }

    fun confirmDelete() {
        val id = mutableState.value.confirmDeleteId ?: return
        if (mutableState.value.benchmark.modelId == id) stopBenchmark()
        mutableState.update { it.copy(confirmDeleteId = null, status = "Deleting…") }
        viewModelScope.launch(Dispatchers.IO) {
            if (liteRtRuntime.list().any { it.id == id }) {
                liteRtRuntime.remove(id)
            } else {
                runtime.remove(id)
            }
            if (prefs.getString(KEY_LOCAL_MODEL, null) == id) prefs.edit { remove(KEY_LOCAL_MODEL) }
            refresh(scan = false)
            mutableState.update { it.copy(status = "Removed from the app list.") }
        }
    }

    fun showAllFilesExplanation() = mutableState.update { it.copy(explainAllFiles = true) }

    fun dismissAllFilesExplanation() = mutableState.update { it.copy(explainAllFiles = false) }

    fun allFilesSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }

    fun onReturnedFromSettings() = refresh(scan = true)

    private fun enqueue(metadata: ai.droidcommand.llm.local.ModelMetadata) {
        val snap = runtime.resources.memory?.snapshot()
        val size = metadata.sizeBytes
        if (size != null && snap != null) {
            val fit = RamFit.assess(size, metadata.contextTokens, snap.totalBytes, snap.availableBytes)
            if (fit.verdict == RamFitVerdict.TOO_BIG) {
                mutableState.update { it.copy(status = fit.reason) }
                return
            }
        }
        when (val result = downloads.enqueue(metadata)) {
            EnqueueResult.Enqueued -> {
                mutableState.update { it.copy(status = "Downloading ${metadata.displayName}…") }
                watchDownload(metadata)
            }
            is EnqueueResult.Refused -> mutableState.update { it.copy(status = result.reason) }
        }
    }

    private fun watchDownload(metadata: ModelMetadata) {
        val id = metadata.id
        if (downloadJobs.containsKey(id)) return
        downloadJobs[id] = viewModelScope.launch {
            downloads.observe(metadata).collect { state ->
                val finished = state is ModelDownloadState.Installed
                mutableState.update { ui ->
                    ui.copy(
                        catalog = ui.catalog.map { row ->
                            if (row.entry.metadata.id == id) {
                                row.copy(download = state, installed = finished || row.installed)
                            } else {
                                row
                            }
                        },
                        hubFiles = ui.hubFiles.map { row ->
                            if (hubId(row.file) == id) {
                                row.copy(download = state, installed = finished || row.installed, installedId = row.installedId ?: id.takeIf { finished })
                            } else {
                                row
                            }
                        },
                        status = when (state) {
                            ModelDownloadState.Installed -> "Downloaded and verified."
                            is ModelDownloadState.Failed -> state.reason
                            else -> ui.status
                        },
                    )
                }
                if (finished) refresh(scan = false)
            }
        }
    }

    private fun applyLiteRtImport(outcome: LiteRtImportOutcome) {
        when (outcome) {
            is LiteRtImportOutcome.Imported -> {
                selectForChat(outcome.model.id)
                mutableState.update {
                    it.copy(
                        importing = false,
                        liteRtInstalled = liteRtRuntime.list(),
                        activeId = outcome.model.id,
                        status = "Imported ${outcome.model.label}. Chat now uses the faster engine.",
                    )
                }
            }
            is LiteRtImportOutcome.Duplicate -> {
                selectForChat(outcome.id)
                mutableState.update {
                    it.copy(
                        importing = false,
                        liteRtInstalled = liteRtRuntime.list(),
                        activeId = outcome.id,
                        status = "That file is already imported. Selected it.",
                    )
                }
            }
            is LiteRtImportOutcome.Rejected -> mutableState.update { it.copy(importing = false, status = outcome.reason) }
            is LiteRtImportOutcome.Failed -> mutableState.update { it.copy(importing = false, status = outcome.reason) }
        }
        refresh(scan = false)
    }

    private fun applyImport(outcome: ImportOutcome) {
        val models = runtime.list()
        when (outcome) {
            is ImportOutcome.Imported -> {
                selectForChat(outcome.model.id)
                val suffix = ramSuffix(outcome.model.metadata.sizeBytes, outcome.model.metadata.contextTokens) +
                    outcome.note?.let { " $it" }.orEmpty()
                mutableState.update {
                    it.copy(importing = false, installed = models, activeId = outcome.model.id, status = "Imported ${outcome.model.label}. Chat now runs on this device.$suffix")
                }
            }
            is ImportOutcome.Duplicate -> {
                selectForChat(outcome.id)
                mutableState.update {
                    it.copy(importing = false, installed = models, activeId = outcome.id, status = "That file is already imported. Selected it.")
                }
            }
            is ImportOutcome.Rejected -> mutableState.update { it.copy(importing = false, status = outcome.reason) }
            is ImportOutcome.Failed -> mutableState.update { it.copy(importing = false, status = outcome.reason) }
        }
        refresh(scan = false)
    }

    private fun copyOrOpen(uri: Uri, name: String, size: Long?, cancel: AtomicBoolean): ImportOutcome {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return ImportOutcome.Failed("The file could not be opened.")
        var reported = 0L
        val copied = stream.use {
            runtime.importModel(name, it, size, cancelled = cancel::get) { bytes ->
                if (bytes - reported >= PROGRESS_STEP_BYTES) {
                    reported = bytes
                    val of = size?.takeIf { total -> total > 0 }?.let { total -> " of ${total / MEGABYTE}" }.orEmpty()
                    mutableState.update { ui -> ui.copy(status = "Importing… ${bytes / MEGABYTE}$of MB copied") }
                }
            }
        }
        if (copied !is ImportOutcome.Failed || !copied.reason.contains(LocalModelImporter.NOT_ENOUGH_STORAGE)) return copied
        val path = realPathFromFd(uri)
        if (path != null) return runtime.importExisting(File(path))
        return ImportOutcome.Failed(
            copied.reason + " Grant all-files access in Settings if the model should stay in shared storage instead of being copied.",
        )
    }

    private fun realPathFromFd(uri: Uri): String? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val linked = Os.readlink("/proc/self/fd/${pfd.fd}")
            linked.takeIf { it.startsWith("/") && File(it).canRead() }
        }
    }.getOrNull()

    private fun takePersistable(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers grant only a one-shot URI; the copy below still runs in this callback.
        }
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun sizeOf(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    private fun ramSuffix(sizeBytes: Long?, contextTokens: Int): String {
        val size = sizeBytes ?: return ""
        val snap = runtime.resources.memory?.snapshot() ?: return ""
        val fit = RamFit.assess(size, contextTokens, snap.totalBytes, snap.availableBytes)
        return if (fit.verdict == RamFitVerdict.TOO_BIG || fit.verdict == RamFitVerdict.TIGHT) " ${fit.reason}" else ""
    }

    private fun ram(size: Long, contextTokens: Int, snap: ai.droidcommand.llm.local.MemorySnapshot?): RamFitAssessment {
        val total = snap?.totalBytes ?: deviceTotal()
        val available = snap?.availableBytes ?: deviceAvailable()
        return RamFit.assess(size, contextTokens, total, available)
    }

    private fun deviceTotal(): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return info.totalMem
    }

    private fun deviceAvailable(): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return info.availMem
    }

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE.let {
                androidx.core.content.ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }

    private fun scanStatus(allFiles: Boolean, count: Int): String = when {
        allFiles && count == 0 -> "No .gguf files in Download, Download/models, Documents/models, or /sdcard/models."
        allFiles -> "Found $count .gguf file(s) in shared storage."
        else -> "Shared-storage scan needs all-files access (optional). The picker below works without it."
    }

    /** Choosing an on-device model ends a PC-hosted choice: Chat has exactly one place it sends a message. */
    private fun selectForChat(id: String) = prefs.edit {
        putString(KEY_LOCAL_MODEL, id)
        remove(PcHostChoice.KEY_PC_HOST)
    }

    private companion object {
        const val KEY_LOCAL_MODEL = "local_model_id"
        const val DEFAULT_CONTEXT = 2048
        const val MEGABYTE = 1024L * 1024L
        const val PROGRESS_STEP_BYTES = 64L * MEGABYTE

        fun hubId(file: HuggingFaceGgufFile): String = "hf-" + (file.sha256 ?: file.fileName).take(16)
    }
}

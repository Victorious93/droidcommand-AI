package ai.droidcommand.app.litert

import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.llm.litert.LiteRtBackendKind
import ai.droidcommand.llm.litert.LiteRtDeviceCapabilities
import ai.droidcommand.llm.litert.LiteRtEngine
import ai.droidcommand.llm.litert.LiteRtFileName
import ai.droidcommand.llm.litert.LiteRtImportOutcome
import ai.droidcommand.llm.litert.LiteRtModelFile
import ai.droidcommand.llm.litert.LiteRtModelImporter
import ai.droidcommand.llm.litert.LiteRtModelRecord
import ai.droidcommand.llm.litert.LiteRtModelRegistry
import ai.droidcommand.llm.litert.LiteRtProviderResources
import ai.droidcommand.llm.litert.UnavailableLiteRtEngine
import ai.droidcommand.llm.litert.android.LiteRtAndroidEngine
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * `.litertlm` files the owner picked. Separate from GGUF [ai.droidcommand.app.localmodels.LocalModelRuntime].
 * There is no download here.
 */
@Singleton
class LiteRtModelRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val settings: LiteRtSettings,
) {
    private val dir = File(context.filesDir, DIRECTORY)
    private val registry = LiteRtModelRegistry(dir)
    private val importer = LiteRtModelImporter(dir)
    private val lock = Any()
    private var models: List<LiteRtModelRecord>? = null

    val resources = LiteRtProviderResources(
        enabled = { capabilities.load().fasterEngineEnabled },
        model = { id -> list().firstOrNull { it.id == id } },
        preferredBackend = { settings.backend() },
        capabilities = { LiteRtDeviceCapabilities.unknown() },
        engineFor = { record, backend -> newEngine(record, backend) },
        // Advanced → Faster engine tools (off by default): read at each turn, so switching it applies to the next message.
        toolsEnabled = { capabilities.load().fasterEngineToolsEnabled },
    )

    fun list(): List<LiteRtModelRecord> = synchronized(lock) { current() }

    fun importModel(name: String, input: InputStream, expectedBytes: Long?, cancelled: () -> Boolean = { false }, onProgress: (Long) -> Unit = {}): LiteRtImportOutcome {
        val known = list().map { it.id }.toSet()
        val outcome = importer.importFrom(name, input, expectedBytes, known, onProgress, cancelled)
        if (outcome is LiteRtImportOutcome.Imported) remember(outcome.model)
        return outcome
    }

    fun importExisting(file: File): LiteRtImportOutcome {
        val known = list().map { it.id }.toSet()
        val outcome = importer.importExisting(file, known)
        if (outcome is LiteRtImportOutcome.Imported) remember(outcome.model)
        return outcome
    }

    fun remove(id: String) {
        synchronized(lock) {
            val all = current()
            val target = all.firstOrNull { it.id == id } ?: return
            val kept = all - target
            registry.save(kept)
            models = kept
            File(target.path).takeIf { it.canonicalPath.startsWith(dir.canonicalPath) }?.delete()
        }
        resources.close()
    }

    fun nativeLibraryProblem(): String? {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        if (abis.none { it == "arm64-v8a" }) return LiteRtModelFile.UNAVAILABLE
        return try {
            Class.forName("com.google.ai.edge.litertlm.Engine")
            null
        } catch (_: Throwable) {
            LiteRtModelFile.UNAVAILABLE
        }
    }

    fun looksLikeLitertlm(name: String?): Boolean = LiteRtFileName.looksLikeLitertlm(name)

    fun preferredBackend(): LiteRtBackendKind = settings.backend()

    private fun current(): List<LiteRtModelRecord> {
        models?.let { return it }
        val loaded = registry.load()
        models = loaded
        return loaded
    }

    private fun remember(model: LiteRtModelRecord) {
        synchronized(lock) {
            val updated = current() + model
            registry.save(updated)
            models = updated
        }
    }

    private fun newEngine(record: LiteRtModelRecord, backend: LiteRtBackendKind): LiteRtEngine =
        try {
            LiteRtAndroidEngine(
                modelPath = record.path,
                backend = backend,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir.orEmpty(),
                cacheDir = File(dir, "cache").apply { mkdirs() }.absolutePath,
            )
        } catch (e: LinkageError) {
            UnavailableLiteRtEngine(backend, LiteRtModelFile.UNAVAILABLE)
        } catch (e: Exception) {
            UnavailableLiteRtEngine(backend, e.message ?: LiteRtModelFile.UNAVAILABLE)
        }

    companion object {
        const val DIRECTORY = "litert-models"
    }
}

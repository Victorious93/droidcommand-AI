package ai.droidcommand.app.customassistants

import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.app.bots.BotToolOption
import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.skills.SkillFilesLocations
import ai.droidcommand.assistants.AssistantAccent
import ai.droidcommand.assistants.AssistantExchange
import ai.droidcommand.assistants.AssistantGlyph
import ai.droidcommand.assistants.AssistantImportPreview
import ai.droidcommand.assistants.AssistantImportResult
import ai.droidcommand.assistants.AssistantLimits
import ai.droidcommand.assistants.AssistantModelChoice
import ai.droidcommand.assistants.AssistantModelSource
import ai.droidcommand.assistants.AssistantStore
import ai.droidcommand.assistants.AssistantToolPolicy
import ai.droidcommand.assistants.CustomAssistant
import ai.droidcommand.assistants.DefaultAssistants
import ai.droidcommand.config.AssistantCapability
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.pchost.PcHostKind
import ai.droidcommand.llm.pchost.PcHostSettingsStore
import ai.droidcommand.skills.SkillDiscovery
import android.content.Context
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import javax.inject.Inject

data class AssistantModelOption(
    val label: String,
    val choice: AssistantModelChoice,
)

data class AssistantsUi(
    val enabled: Boolean = false,
    val assistants: List<CustomAssistant> = emptyList(),
    val activeId: String = DefaultAssistants.ID,
    val tools: List<BotToolOption> = emptyList(),
    val skills: List<String> = emptyList(),
    val models: List<AssistantModelOption> = emptyList(),
    val error: String? = null,
    val status: String? = null,
    val pendingDelete: CustomAssistant? = null,
    val importDraft: String = "",
    val importPreview: AssistantImportPreview? = null,
)

@HiltViewModel
class AssistantsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: AssistantStore,
    private val capabilities: AssistantCapabilitySettingsStore,
    private val registry: ToolRegistry,
    private val onDeviceModels: LocalModelRuntime,
    private val liteRtRuntime: LiteRtModelRuntime,
    private val pcHostStore: PcHostSettingsStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(snapshot())
    val state: StateFlow<AssistantsUi> = mutable.asStateFlow()

    fun refresh() {
        mutable.value = snapshot(importDraft = mutable.value.importDraft, importPreview = mutable.value.importPreview)
    }

    fun turnOn() {
        capabilities.save(capabilities.load().copy(customAssistantsEnabled = true))
        refresh()
    }

    fun save(
        id: String?,
        name: String,
        instructions: String,
        glyph: AssistantGlyph,
        accent: AssistantAccent,
        model: AssistantModelChoice,
        temperature: Double?,
        maxOutputTokens: Int?,
        allowedTools: Set<String>,
        allowedSkills: Set<String>,
        declaredTools: List<String> = emptyList(),
        declaredSkills: List<String> = emptyList(),
        enabled: Boolean = true,
    ): Boolean {
        if (!featureOn()) {
            mutable.update { it.copy(error = "Custom assistants are off. Turn them on under Advanced → Built-in features.") }
            return false
        }
        AssistantLimits.validate(name, instructions, temperature, maxOutputTokens)?.let { problem ->
            mutable.update { it.copy(error = problem, status = null) }
            return false
        }
        val appTools = registry.list().map { it.name }.toSet()
        val narrowed = AssistantToolPolicy.narrow(allowedTools, appTools)
        val assistant = CustomAssistant(
            id = id ?: UUID.randomUUID().toString(),
            name = name.trim(),
            instructions = instructions.trim(),
            glyph = glyph,
            accent = accent,
            model = model,
            temperature = temperature,
            maxOutputTokens = maxOutputTokens,
            allowedTools = narrowed,
            allowedSkills = allowedSkills,
            declaredTools = declaredTools.ifEmpty { narrowed.sorted() },
            declaredSkills = declaredSkills.ifEmpty { allowedSkills.sorted() },
            enabled = enabled,
            builtIn = false,
        )
        if (id == DefaultAssistants.ID) {
            mutable.update { it.copy(error = "The default assistant stays as today's Chat. Make a new one instead.", status = null) }
            return false
        }
        store.save(assistant)
        refresh()
        mutable.update { it.copy(status = "Saved \"${assistant.name}\".", error = null) }
        return true
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val current = store.load(id) ?: return
        if (current.builtIn) return
        store.save(current.copy(enabled = enabled))
        refresh()
    }

    fun askDelete(assistant: CustomAssistant) {
        if (assistant.builtIn) return
        mutable.update { it.copy(pendingDelete = assistant) }
    }

    fun cancelDelete() = mutable.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val assistant = mutable.value.pendingDelete ?: return
        store.delete(assistant.id)
        refresh()
        mutable.update { it.copy(pendingDelete = null, status = "Deleted \"${assistant.name}\".") }
    }

    fun setActive(id: String) {
        val assistant = store.load(id) ?: return
        if (!assistant.enabled && !assistant.builtIn) {
            mutable.update { it.copy(error = "Turn this assistant on after you have read it.") }
            return
        }
        store.setActiveId(id)
        refresh()
    }

    fun setImportDraft(text: String) = mutable.update { it.copy(importDraft = text, importPreview = null, error = null) }

    fun previewImport() {
        if (!featureOn()) {
            mutable.update { it.copy(error = "Custom assistants are off. Turn them on under Advanced → Built-in features.") }
            return
        }
        when (val result = AssistantExchange.preview(mutable.value.importDraft)) {
            is AssistantImportResult.Failure -> mutable.update { it.copy(error = result.reason, importPreview = null) }
            is AssistantImportResult.Ready -> mutable.update { it.copy(importPreview = result.preview, error = null) }
        }
    }

    fun commitImport() {
        val preview = mutable.value.importPreview ?: return
        val assistant = AssistantExchange.commit(preview)
        store.save(assistant)
        refresh()
        mutable.update {
            it.copy(
                importDraft = "",
                importPreview = null,
                status = "Imported \"${assistant.name}\" off. Read it, then tick tools and turn it on.",
            )
        }
    }

    fun dismissImport() = mutable.update { it.copy(importPreview = null) }

    fun exportJson(assistant: CustomAssistant): String = AssistantExchange.export(assistant)

    fun exportPlain(assistant: CustomAssistant): String = AssistantExchange.exportPlain(assistant)

    private fun featureOn(): Boolean = capabilities.load().isEnabled(AssistantCapability.CUSTOM_ASSISTANTS)

    private fun snapshot(importDraft: String = "", importPreview: AssistantImportPreview? = null): AssistantsUi {
        val on = featureOn()
        val tools = registry.list().map {
            BotToolOption(
                name = it.name,
                description = it.description,
                risky = it.requiresConfirmation || it.requiresRoot || it.securityLevel != SecurityLevel.NORMAL,
            )
        }.sortedBy { it.name }
        val skills = runCatching {
            SkillDiscovery().discover(SkillFilesLocations.skillsDir(context.filesDir.toPath())).discovered.map { it.manifest.name }
        }.getOrDefault(emptyList())
        val models = modelOptions()
        return AssistantsUi(
            enabled = on,
            assistants = store.list(),
            activeId = store.activeId(),
            tools = tools,
            skills = skills,
            models = models,
            error = if (on) null else "Custom assistants are off. Turn them on under Advanced → Built-in features.",
            importDraft = importDraft,
            importPreview = importPreview,
        )
    }

    private fun modelOptions(): List<AssistantModelOption> {
        val options = mutableListOf(AssistantModelOption("Use the model already selected in Chat", AssistantModelChoice.CURRENT))
        CloudProviderCatalog.all.forEach { spec ->
            options += AssistantModelOption(
                "Cloud · ${spec.label} · ${spec.defaultModel}",
                AssistantModelChoice(AssistantModelSource.CLOUD, spec.id, spec.defaultModel),
            )
        }
        onDeviceModels.list().forEach { model ->
            options += AssistantModelOption(
                "On this phone · ${model.label}",
                AssistantModelChoice(AssistantModelSource.LOCAL, modelId = model.id),
            )
        }
        liteRtRuntime.list().forEach { model ->
            options += AssistantModelOption(
                "Faster engine · ${model.label}",
                AssistantModelChoice(AssistantModelSource.LOCAL, modelId = model.id),
            )
        }
        PcHostKind.entries.forEach { kind ->
            val saved = runCatching { pcHostStore.load(kind) }.getOrNull()
            if (saved != null) {
                options += AssistantModelOption(
                    "PC · ${kind.label}",
                    AssistantModelChoice(AssistantModelSource.PC, kind.id, saved.model.takeIf { it.isNotBlank() }),
                )
            }
        }
        return options
    }
}

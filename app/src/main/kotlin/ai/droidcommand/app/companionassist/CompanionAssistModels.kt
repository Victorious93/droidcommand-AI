package ai.droidcommand.app.companionassist

import ai.droidcommand.security.CompanionModel

/** Where a selectable model runs. Internal to the app: callers only ever see [CompanionModel]. */
sealed class CompanionModelTarget {
    data class Cloud(val providerId: String, val model: String) : CompanionModelTarget()

    data class Local(val localId: String) : CompanionModelTarget()
}

data class CompanionModelEntry(val model: CompanionModel, val target: CompanionModelTarget)

/** A cloud provider the owner has configured (a key is stored) and the model it would use. Holds no key. */
data class ConfiguredCloud(val providerId: String, val providerLabel: String, val model: String)

/** The result of looking up a requested model id. */
sealed class CompanionModelChoice {
    /** No model requested: the existing default path runs unchanged. */
    data object UseDefault : CompanionModelChoice()

    data class Selected(val entry: CompanionModelEntry) : CompanionModelChoice()

    data object Unknown : CompanionModelChoice()
}

/**
 * Builds the model list for COMPANION_ASSIST task `models` from what the app has configured, and resolves a
 * per-request model id. Pure, so it is JVM-tested. Ids: `local:<importedModelId>` and `<providerId>:<model>`.
 * Never reads, stores or returns keys, endpoints or tokens.
 */
object CompanionAssistModels {
    const val LOCAL_PROVIDER = "local"

    fun build(
        locals: List<Pair<String, String>>,
        clouds: List<ConfiguredCloud>,
    ): List<CompanionModelEntry> {
        val out = mutableListOf<CompanionModelEntry>()
        for ((id, label) in locals) {
            out += CompanionModelEntry(
                CompanionModel("local:$id", label, LOCAL_PROVIDER),
                CompanionModelTarget.Local(id),
            )
        }
        for (c in clouds) {
            out += CompanionModelEntry(
                CompanionModel("${c.providerId}:${c.model}", "${c.model} (${c.providerLabel})", c.providerId),
                CompanionModelTarget.Cloud(c.providerId, c.model),
            )
        }
        return out.distinctBy { it.model.id }
    }

    /**
     * The id the no-model path would use right now: the chat's last on-device pick when set, else the last
     * cloud provider. Null when that choice is not in [entries] (for example no key stored).
     */
    fun defaultId(
        entries: List<CompanionModelEntry>,
        localModelId: String?,
        providerId: String?,
        providerModel: (String) -> String?,
    ): String? {
        if (localModelId != null) {
            return entries.firstOrNull { it.target == CompanionModelTarget.Local(localModelId) }?.model?.id
        }
        val pid = providerId ?: return null
        val model = providerModel(pid) ?: return null
        return entries.firstOrNull { it.target == CompanionModelTarget.Cloud(pid, model) }?.model?.id
    }

    fun resolve(requested: String?, entries: List<CompanionModelEntry>): CompanionModelChoice {
        if (requested == null) return CompanionModelChoice.UseDefault
        val hit = entries.firstOrNull { it.model.id == requested } ?: return CompanionModelChoice.Unknown
        return CompanionModelChoice.Selected(hit)
    }
}

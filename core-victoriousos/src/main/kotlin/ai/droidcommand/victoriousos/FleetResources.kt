package ai.droidcommand.victoriousos

/**
 * Optional `vos_resources` block for Fleet protocol 1.x hello/heartbeat.
 * It is additive: 1.0/1.1 coordinators that only read `operations` and `device_state` keep working.
 * The coordinator is never given a prompt or conversation — only resource numbers the owner already
 * allowed DroidCommand-AI to report.
 */
object FleetResources {
    const val KEY = "vos_resources"

    /**
     * Inserts [resources] at [KEY] on a capabilities object (hello) or a heartbeat payload.
     * Existing keys are left untouched. Returns a new map.
     */
    fun attach(container: Map<String, Any?>, resources: Map<String, Any?>): Map<String, Any?> {
        require(resources["schema"] == 1L || resources["schema"] == 1) { "vos_resources.schema must be 1" }
        return LinkedHashMap(container).apply { put(KEY, resources) }
    }

    /** Attaches to a JSON object string; if [resources] is null, the input is returned unchanged. */
    fun attachJson(containerJson: String, resources: Map<String, Any?>?): String {
        if (resources == null) return containerJson
        return JsonLite.write(attach(JsonLite.obj(containerJson), resources))
    }
}

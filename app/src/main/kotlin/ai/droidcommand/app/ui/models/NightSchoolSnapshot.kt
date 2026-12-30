package ai.droidcommand.app.ui.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream

internal data class TrainingVersion(
    val id: String,
    val train: Int,
    val exam: Int,
    val baseLoss: Double,
    val adapterLoss: Double,
)

internal data class NightSchoolSnapshot(val active: String?, val versions: List<TrainingVersion>) {
    companion object {
        private val versionPattern = Regex("[0-9a-f]{32}")

        private fun id(value: JsonPrimitive): String {
            require(value.isString && versionPattern.matches(value.content))
            return value.content
        }

        fun read(input: InputStream): NightSchoolSnapshot {
            val bytes = ByteArray(65537)
            var used = 0
            while (used < bytes.size) {
                val count = input.read(bytes, used, bytes.size - used)
                if (count < 0) break
                require(count > 0)
                used += count
            }
            require(used in 1..65536)
            val root = Json.parseToJsonElement(bytes.decodeToString(0, used, throwOnInvalidSequence = true)).jsonObject
            require(root.keys == setOf("active", "versions_newest_first"))
            val selected = root.getValue("active").jsonPrimitive
            val active = if (selected == JsonNull) null else id(selected)
            val rows = root.getValue("versions_newest_first").jsonArray
            require(rows.size <= 200)
            val versions = rows.map { element ->
                val row = element.jsonObject
                require(row.keys == setOf("version", "train", "exam", "base_loss", "adapter_loss"))
                fun number(key: String) = row.getValue(key).jsonPrimitive.also { require(!it.isString) }
                fun count(key: String) = number(key).int.also { require(it > 0) }
                fun loss(key: String) = number(key).double.also { require(it.isFinite() && it >= 0) }
                TrainingVersion(id(row.getValue("version").jsonPrimitive), count("train"), count("exam"), loss("base_loss"), loss("adapter_loss"))
            }
            val ids = versions.map { it.id }.toSet()
            require(ids.size == versions.size && (active == null || active in ids))
            return NightSchoolSnapshot(active, versions)
        }
    }
}

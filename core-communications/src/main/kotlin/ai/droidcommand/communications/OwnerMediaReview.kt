package ai.droidcommand.communications

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** One owner gesture, one draft attempt. Never retain the attachment between checks. */
class OwnerMediaReview private constructor(
    val scope: Scope,
    private val fingerprint: ByteArray,
    private val created: Long,
    private val clock: () -> Long,
) {
    data class Scope(
        val bot: String,
        val conversation: String,
        val grant: String,
        val handle: String,
        val name: String,
        val recipient: String,
        val limit: Int,
    )

    private val used = AtomicBoolean()
    val draftId = MediaDraftIds.of("owner", scope.bot, UUID.randomUUID().toString())

    private fun fresh(): Boolean = clock() - created in 0L until 60_000L

    fun consume(current: Scope, payload: JsonObject): JsonObject? {
        if (!used.compareAndSet(false, true) || current != scope || !fresh()) return null
        val file = VictorFilesReviewPayload.decode(payload, scope.handle, scope.name, scope.limit) ?: return null
        return try {
            if (!MessageDigest.isEqual(fingerprint, digest(file))) return null
            val attachment = buildJsonObject {
                put("name", file.safeName.replace(Regex("[^a-zA-Z0-9._ -]"), "_"))
                put("mime", file.mime)
                put("data_b64", Base64.getEncoder().encodeToString(file.bytes))
            }
            val params = buildJsonObject {
                put("draftId", draftId)
                put("conversation", scope.conversation)
                put("expected_recipient", scope.recipient)
                put("channel", "mms")
                put("body", "")
                put("attachments", JsonArray(listOf(attachment)))
            }
            params.takeIf { fresh() }
        } finally {
            file.bytes.fill(0)
        }
    }

    companion object {
        private fun digest(file: VictorFilesReviewAttachment): ByteArray =
            MessageDigest.getInstance("SHA-256").apply {
                update(file.mime.toByteArray())
                update(0.toByte())
            }.digest(file.bytes)

        fun bind(scope: Scope, payload: JsonObject, clock: () -> Long = { System.nanoTime() / 1_000_000 }): OwnerMediaReview? {
            val file = VictorFilesReviewPayload.decode(payload, scope.handle, scope.name, scope.limit) ?: return null
            return try {
                OwnerMediaReview(scope, digest(file), clock(), clock)
            } finally {
                file.bytes.fill(0)
            }
        }
    }
}

package ai.droidcommand.communications

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * VictorSMS media review drafts are addressed by a draft id derived from the caller, bot and request id.
 * The same request therefore names the same draft after a restart; the id is stored on the unknown
 * reservation so a later lookup does not need the original bot field from the receipt.
 */
object MediaDraftIds {
    val CAPABILITIES = setOf("communications.send_mms", "communications.send_attachment", "communications.send_voice_message")

    fun of(caller: String, botId: String?, requestId: String): String {
        val seed = buildJsonObject {
            put("caller", caller)
            put("bot", botId.orEmpty())
            put("request", requestId)
        }
        return PREFIX + Hashes.sha256(seed.toString()).take(HASH_CHARS)
    }

    private const val PREFIX = "dca-media-"
    private const val HASH_CHARS = 48
}

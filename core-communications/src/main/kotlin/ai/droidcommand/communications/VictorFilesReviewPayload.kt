package ai.droidcommand.communications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

/** The narrow inline route used for owner-reviewed VictorSMS media drafts, not general carrier limits. */
internal object ReviewedMmsMedia {
    const val MAX_BYTES = 128 * 1024
    private val types = setOf("image/jpeg", "image/png", "image/gif", "audio/amr", "audio/mpeg", "audio/mp4")

    fun limits(maxInlineBytes: Int): MediaLimits = MediaLimits(maxInlineBytes.coerceIn(0, MAX_BYTES).toLong(), types)
}

/** A freshly decoded snapshot. Not an approval, receipt or delivery claim. Do not log or persist its content. */
internal class VictorFilesReviewAttachment(
    val safeName: String,
    val mime: String,
    val kind: MediaKind,
    val bytes: ByteArray,
)

/**
 * Counterpart of the proposed VictorFiles scoped attachment review contract (#90).
 * Decode only a response to an authenticated request for the exact selected grant/handle.
 * The caller must independently enforce the paired identity, bot/conversation, live grants,
 * emergency stop, recipient preflight and explicit owner review. This parser grants none of them.
 * It is intentionally not registered with the fleet controller or exposed to models.
 */
internal object VictorFilesReviewPayload {
    private val handlePattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private val fields = setOf("attachmentHandle", "displayName", "mime", "data_b64")

    fun decode(
        payload: JsonObject,
        expectedHandle: String,
        expectedName: String,
        maxInlineBytes: Int,
    ): VictorFilesReviewAttachment? {
        if (payload.keys != fields || maxInlineBytes <= 0 || !handlePattern.matches(expectedHandle) || !validName(expectedName)) return null
        fun string(key: String): String? = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (string("attachmentHandle") != expectedHandle || string("displayName") != expectedName) return null
        val declaredMime = string("mime")?.takeIf { it.length in 1..128 && it.none(Char::isISOControl) } ?: return null
        val cap = maxInlineBytes.coerceAtMost(ReviewedMmsMedia.MAX_BYTES)
        val encoded = string("data_b64") ?: return null
        // Bound allocation before decoding; the decoded length is independently checked.
        if (encoded.length !in 4..(((cap + 2) / 3) * 4) || encoded.length % 4 != 0) return null
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > cap || Base64.getEncoder().encodeToString(bytes) != encoded) return null
        val check = AttachmentValidator.validate(
            expectedName, declaredMime, bytes.take(512).toByteArray(), bytes.size.toLong(), ReviewedMmsMedia.limits(cap),
        ) as? AttachmentCheck.Ok ?: return null
        return VictorFilesReviewAttachment(check.safeName, check.mime, check.kind, bytes)
    }

    private fun validName(name: String): Boolean =
        name.length in 1..160 && name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
}

/** Local compatibility check only. No recipient, draft, receipt or retained file. */
object VictorFilesMediaCheck {
    data class Summary(val mime: String, val size: Int)

    fun inspect(payload: JsonObject, handle: String, name: String): Summary? {
        val file = VictorFilesReviewPayload.decode(payload, handle, name, ReviewedMmsMedia.MAX_BYTES) ?: return null
        return try {
            Summary(file.mime, file.bytes.size)
        } finally {
            file.bytes.fill(0)
        }
    }
}

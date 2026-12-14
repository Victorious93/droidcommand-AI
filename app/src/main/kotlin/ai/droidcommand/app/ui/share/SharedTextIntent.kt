package ai.droidcommand.app.ui.share

import android.content.Intent

/** Never opens a stream or URI, coerces ClipData, launches an Intent, or forwards the offered text. */
internal fun readSharedPlainText(intent: Intent): String? {
    if (!SharedTextPolicy.allows(intent.action, intent.type, hasAttachments = false)) return null
    return try {
        if (intent.data != null || intent.selector != null ||
            intent.hasExtra(Intent.EXTRA_STREAM) || intent.hasExtra(Intent.EXTRA_HTML_TEXT)
        ) {
            return null
        }
        // Android can mirror EXTRA_TEXT into ClipData. Allow only the same single plain string.
        val copied = intent.clipData?.let { clip ->
            val description = clip.description
            if (clip.itemCount != 1 || description.mimeTypeCount != 1 ||
                description.getMimeType(0) != "text/plain"
            ) {
                return null
            }
            val item = clip.getItemAt(0)
            if (item.uri != null || item.intent != null || item.htmlText != null) return null
            item.text ?: return null
        }
        SharedTextPolicy.preview(intent.getCharSequenceExtra(Intent.EXTRA_TEXT), copied)
    } catch (_: RuntimeException) {
        // A malformed cross-process extra isn't an invitation to fall back to other fields.
        null
    }
}

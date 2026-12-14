package ai.droidcommand.app.ui.share

import android.content.Intent
import android.net.Uri

/** Recognizes one narrow temporary permission offer. Never queries a provider. */
internal class SharedImageOffer(val uri: Uri, val mime: String)

@Suppress("DEPRECATION")
internal fun readSharedImageOffer(intent: Intent): SharedImageOffer? {
    val mime = intent.type ?: return null
    if (intent.action != Intent.ACTION_SEND || !SharedImagePolicy.allowsMime(mime)) return null
    val forbiddenGrants = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 || intent.flags and forbiddenGrants != 0) {
        return null
    }
    return try {
        if (intent.data != null || intent.selector != null ||
            intent.hasExtra(Intent.EXTRA_TEXT) || intent.hasExtra(Intent.EXTRA_HTML_TEXT)
        ) {
            return null
        }
        val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return null
        // Refuse user-qualified/cross-profile authorities, file paths and other schemes.
        val authority = uri.encodedAuthority ?: return null
        if (uri.scheme != "content" || !authority.matches(Regex("[A-Za-z0-9_.-]+")) || uri.fragment != null) return null
        val clip = intent.clipData ?: return null
        val description = clip.description
        if (clip.itemCount != 1 || description.mimeTypeCount != 1 || description.getMimeType(0) != mime) return null
        val item = clip.getItemAt(0)
        if (item.uri != uri || item.intent != null || item.text != null || item.htmlText != null) return null
        SharedImageOffer(uri, mime)
    } catch (_: RuntimeException) {
        null
    }
}

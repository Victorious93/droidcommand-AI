package ai.droidcommand.app.ui.share

import android.net.Uri

/** Recognizes one narrow temporary permission offer. Never queries a provider. */
internal class SharedImageOffer(val uri: Uri, val mime: String)

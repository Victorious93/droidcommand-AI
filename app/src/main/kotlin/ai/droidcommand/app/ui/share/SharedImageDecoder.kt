package ai.droidcommand.app.ui.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Inspects and decodes the same caller-owned private snapshot, never a changing provider stream. */
internal fun decodeSharedImage(bytes: ByteArray, type: String, cancelled: () -> Boolean): Bitmap? {
    if (cancelled() || !SharedImagePolicy.matchesMime(bytes, type)) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (cancelled() || bounds.outMimeType != type || !SharedImagePolicy.allowsDimensions(bounds.outWidth, bounds.outHeight)) {
            return null
        }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        if (cancelled() || bitmap.width != bounds.outWidth || bitmap.height != bounds.outHeight ||
            bitmap.allocationByteCount > 16_000_000
        ) {
            bitmap.recycle()
            return null
        }
        bitmap
    } catch (_: IllegalArgumentException) {
        null
    }
}

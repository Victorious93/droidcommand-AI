package ai.droidcommand.app.ui.share

import android.content.ClipData
import android.content.ClipDescription
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedTextIntentTest {
    private fun share() = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "synthetic")

    @Test
    fun acceptsOnlyMatchingFrameworkTextClip() {
        assertEquals("synthetic", readSharedPlainText(share()))
        assertEquals("synthetic", readSharedPlainText(share().apply { clipData = ClipData.newPlainText(null, "synthetic") }))
        assertNull(readSharedPlainText(share().apply { clipData = ClipData.newPlainText(null, "different") }))
        val mixed = ClipData(ClipDescription(null, arrayOf("text/plain", "image/png")), ClipData.Item("synthetic"))
        assertNull(readSharedPlainText(share().apply { clipData = mixed }))
        val mirrored = share().apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newPlainText(null, "synthetic")
        }
        assertEquals("synthetic", readSharedPlainText(mirrored))
    }

    @Test
    fun rejectsAttachmentsAndNestedIntentsWithoutOpeningThem() {
        val uri = Uri.parse("content://invalid.example/synthetic")
        assertNull(readSharedPlainText(share().putExtra(Intent.EXTRA_STREAM, uri)))
        assertNull(readSharedPlainText(share().putExtra(Intent.EXTRA_HTML_TEXT, "<b>synthetic</b>")))
        assertNull(readSharedPlainText(share().apply { clipData = ClipData.newRawUri(null, uri) }))
        assertNull(readSharedPlainText(share().apply { clipData = ClipData.newIntent(null, Intent(Intent.ACTION_VIEW, uri)) }))
        val multiple = share().apply {
            clipData = ClipData(ClipDescription(null, arrayOf("text/plain")), ClipData.Item("synthetic")).apply {
                addItem(ClipData.Item("synthetic"))
            }
        }
        assertNull(readSharedPlainText(multiple))
    }

    @Test
    @Suppress("DEPRECATION")
    fun manifestKeepsThePreviewInItsOwnProcess() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val info = context.packageManager.getActivityInfo(ComponentName(context, SharedTextPreviewActivity::class.java), 0)
        assertEquals(context.packageName + ":share_preview", info.processName)
    }
}

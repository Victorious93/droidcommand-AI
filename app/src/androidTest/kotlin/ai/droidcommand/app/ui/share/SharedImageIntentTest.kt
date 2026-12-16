package ai.droidcommand.app.ui.share

import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedImageIntentTest {
    private val fixture = Uri.parse("content://invalid.example/synthetic")

    private fun share(uri: Uri = fixture) = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData(ClipDescription(null, arrayOf("image/png")), ClipData.Item(uri))
    }

    @Test
    fun recognizesOnlyMatchingTemporaryContentUriOffer() {
        val offer = requireNotNull(readSharedImageOffer(share()))
        assertEquals(fixture, offer.uri)
        assertEquals("image/png", offer.mime)
        assertNull(readSharedImageOffer(share().apply { flags = 0 }))
        assertNull(readSharedImageOffer(share().addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)))
        assertNull(readSharedImageOffer(share().addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)))
        assertNull(readSharedImageOffer(share().addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)))
        assertNull(readSharedImageOffer(share(Uri.parse("file:///synthetic.png"))))
        assertNull(readSharedImageOffer(share(Uri.parse("content://10@invalid.example/synthetic"))))
        assertNull(readSharedImageOffer(share().apply { type = "image/*" }))
        assertNull(readSharedImageOffer(share().apply { type = "image/jpeg" }))
        assertNull(readSharedImageOffer(share().putExtra(Intent.EXTRA_STREAM, Uri.parse("content://invalid.example/other"))))
        assertNull(readSharedImageOffer(share().apply { requireNotNull(clipData).addItem(ClipData.Item(fixture)) }))
        assertNull(readSharedImageOffer(share().putExtra(Intent.EXTRA_TEXT, "synthetic text")))
    }
}

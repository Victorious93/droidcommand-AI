package ai.droidcommand.app.ui.share

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class SharedImageDecoderTest {
    @Test
    fun decodesOnlyMatchingBytesAndRefusesCancelledPreview() {
        val input = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888)
        try {
            listOf("image/png" to Bitmap.CompressFormat.PNG, "image/jpeg" to Bitmap.CompressFormat.JPEG).forEach { (type, format) ->
                val output = ByteArrayOutputStream()
                assertTrue(input.compress(format, 90, output))
                val bytes = output.toByteArray()
                val bitmap = requireNotNull(decodeSharedImage(bytes, type) { false })
                try {
                    assertEquals(20, bitmap.width)
                    assertEquals(10, bitmap.height)
                } finally {
                    bitmap.recycle()
                }
                assertNull(decodeSharedImage(bytes, type) { true })
                assertNull(decodeSharedImage(bytes, "image/webp") { false })
                assertNull(decodeSharedImage(bytes.copyOf(4), type) { false })
            }
        } finally {
            input.recycle()
        }
    }
}

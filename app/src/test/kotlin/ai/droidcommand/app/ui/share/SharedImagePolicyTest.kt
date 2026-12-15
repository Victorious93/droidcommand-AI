package ai.droidcommand.app.ui.share

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedImagePolicyTest {
    @Test
    fun `only exact PNG and JPEG types with matching signature are eligible`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())
        assertTrue(SharedImagePolicy.matchesMime(png, "image/png"))
        assertTrue(SharedImagePolicy.matchesMime(jpeg, "image/jpeg"))
        assertFalse(SharedImagePolicy.matchesMime(png, "image/jpeg"))
        assertFalse(SharedImagePolicy.matchesMime(jpeg, "image/jpg"))
        assertFalse(SharedImagePolicy.matchesMime(png.copyOf(7), "image/png"))
        assertFalse(SharedImagePolicy.allowsMime("image/*"))
    }

    @Test
    fun `size limits reject invalid sides and oversized decoded area`() {
        assertTrue(SharedImagePolicy.allowsDimensions(2000, 2000))
        assertFalse(SharedImagePolicy.allowsDimensions(2000, 2001))
        assertFalse(SharedImagePolicy.allowsDimensions(4097, 1))
        assertFalse(SharedImagePolicy.allowsDimensions(0, 2000))
        assertFalse(SharedImagePolicy.allowsDimensions(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun `snapshot stops at one byte over the cap and cancels without returning partial input`() {
        val limit = 4 * 1024 * 1024
        assertEquals(limit, SharedImagePolicy.snapshot(ByteArrayInputStream(ByteArray(limit))) { false }?.size)
        val oversized = ByteArrayInputStream(ByteArray(limit + 2))
        assertNull(SharedImagePolicy.snapshot(oversized) { false })
        assertEquals(1, oversized.available())
        val cancelled = ByteArrayInputStream(ByteArray(16_384))
        var checks = 0
        assertNull(SharedImagePolicy.snapshot(cancelled) { ++checks > 1 })
        assertEquals(8192, cancelled.available())
    }
}

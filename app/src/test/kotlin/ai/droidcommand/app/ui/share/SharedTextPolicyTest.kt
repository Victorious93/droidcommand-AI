package ai.droidcommand.app.ui.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedTextPolicyTest {
    @Test
    fun `the preview is limited to one plain text send without attachment metadata`() {
        assertTrue(SharedTextPolicy.allows("android.intent.action.SEND", "text/plain", hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.SEND_MULTIPLE", "text/plain", hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.VIEW", "text/plain", hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.SEND", "text/html", hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.SEND", "image/png", hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.SEND", null, hasAttachments = false))
        assertFalse(SharedTextPolicy.allows("android.intent.action.SEND", "text/plain", hasAttachments = true))
    }

    @Test
    fun `preview text stays exact including Unicode and newlines`() {
        val offered = "  مرحبا\nSynthetic sample 🐕  "
        assertEquals(offered, SharedTextPolicy.preview(offered))
        assertEquals(offered, SharedTextPolicy.preview(offered, offered))
    }

    @Test
    fun `empty oversized styled and inconsistent text do not reach the preview`() {
        assertNull(SharedTextPolicy.preview(null))
        assertNull(SharedTextPolicy.preview(" \n\t "))
        assertNull(SharedTextPolicy.preview("a".repeat(8193)))
        assertEquals("a".repeat(8192), SharedTextPolicy.preview("a".repeat(8192)))
        assertNull(SharedTextPolicy.preview(StringBuilder("styled or mutable")))
        assertNull(SharedTextPolicy.preview("one", "different"))
        assertNull(SharedTextPolicy.preview("one", StringBuilder("one")))
    }

    @Test
    fun `unsupported control characters and unpaired surrogates are rejected`() {
        assertNull(SharedTextPolicy.preview("one\u0000two"))
        assertNull(SharedTextPolicy.preview("one\u202Etwo"))
        assertNull(SharedTextPolicy.preview("one\uD800two"))
        assertNull(SharedTextPolicy.preview("one\uDC00two"))
        assertEquals("one\r\n\ttwo", SharedTextPolicy.preview("one\r\n\ttwo"))
    }
}

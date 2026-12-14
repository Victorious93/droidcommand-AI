package ai.droidcommand.app.ui.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedTextReviewTest {
    @Test
    fun `only explicit reveal discloses the exact offer`() {
        val review = SharedTextReview("  synthetic text  ")
        assertTrue(review.hasText)
        assertNull(review.visibleText)
        assertEquals("  synthetic text  ", review.reveal().visibleText)
        assertNull(review.visibleText)
    }

    @Test
    fun `a replacement offer does not inherit the earlier reveal`() {
        val prior = SharedTextReview("first").reveal()
        assertEquals("first", prior.visibleText)
        assertNull(SharedTextReview("second").visibleText)
        val cleared = SharedTextReview(null).reveal()
        assertFalse(cleared.hasText)
        assertNull(cleared.visibleText)
    }
}

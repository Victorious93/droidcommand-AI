package ai.droidcommand.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Pins how VictorSMS media review draft ids are derived: the same request must name the same draft after
 * a restart, and different callers, bots or requests must never share one (a shared id would let one
 * request's status lookup read, or stand in for, another's).
 */
class MediaDraftIdsTest {
    private val id = MediaDraftIds.of("com.victorious.bots", "bot-1", "req-1")

    @Test fun sameInputsGiveTheSameId() {
        assertEquals(id, MediaDraftIds.of("com.victorious.bots", "bot-1", "req-1"))
    }

    @Test fun idHasFixedShapeAndLength() {
        assertTrue(Regex("dca-media-[0-9a-f]{48}").matches(id), id)
        assertEquals(id.length, MediaDraftIds.of("x", null, "y").length)
    }

    @Test fun callerBotAndRequestEachChangeTheId() {
        assertNotEquals(id, MediaDraftIds.of("com.other", "bot-1", "req-1"))
        assertNotEquals(id, MediaDraftIds.of("com.victorious.bots", "bot-2", "req-1"))
        assertNotEquals(id, MediaDraftIds.of("com.victorious.bots", "bot-1", "req-2"))
    }

    @Test fun fieldBoundariesCannotBeShifted() {
        // Moving characters between neighbouring fields must not give the same id.
        assertNotEquals(MediaDraftIds.of("ab", "c", "r"), MediaDraftIds.of("a", "bc", "r"))
        assertNotEquals(MediaDraftIds.of("a", "bc", "r"), MediaDraftIds.of("a", "b", "cr"))
        assertNotEquals(MediaDraftIds.of("a\",\"bot\":\"b", "", "r"), MediaDraftIds.of("a", "b", "r"))
    }

    @Test fun missingBotAndEmptyBotShareAnId() {
        // Current behaviour: null is treated as "". Pinned so a change is deliberate.
        assertEquals(MediaDraftIds.of("c", null, "r"), MediaDraftIds.of("c", "", "r"))
    }

    @Test fun capabilitiesAreTheThreeMediaSends() {
        assertEquals(
            setOf("communications.send_mms", "communications.send_attachment", "communications.send_voice_message"),
            MediaDraftIds.CAPABILITIES,
        )
    }
}

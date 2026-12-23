package ai.droidcommand.app.ui.communications

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckedMmsTargetTest {
    private val id = "a".repeat(32)

    private fun reply(recipient: String = "5550100", limit: JsonPrimitive = JsonPrimitive(4096)) = buildJsonObject {
        put("conversation", id)
        put("recipient", recipient)
        put("max_inline_bytes", limit)
    }

    @Test
    fun acceptsTheExactConversationAndPeerLimit() {
        assertEquals(CheckedMmsTarget("5550100", 4096), checkedMmsTarget(id, reply()))
        assertNull(checkedMmsTarget("b".repeat(32), reply()))
    }

    @Test
    fun refusesUnsafeRecipientOrInvalidLimit() {
        for (name in listOf(" ", "12\n34", "12\u202e34", "1".repeat(65))) {
            assertNull(checkedMmsTarget(id, reply(name)))
        }
        for (limit in listOf(JsonPrimitive(0), JsonPrimitive(-1), JsonPrimitive("4096"))) {
            assertNull(checkedMmsTarget(id, reply(limit = limit)))
        }
    }
}

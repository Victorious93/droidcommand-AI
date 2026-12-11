package ai.droidcommand.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Invariants of the capability table and the pure argument rules. These guard the "no send without approval" shape of the catalogue. */
class CatalogTest {
    private fun cap(id: String) = assertNotNull(CommsCatalog.get(id), id)

    @Test fun `ids are unique, namespaced and found by lookup`() {
        val ids = CommsCatalog.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.startsWith("communications.") })
        CommsCatalog.ALL.forEach { assertEquals(it, CommsCatalog.get(it.id)) }
        assertNull(CommsCatalog.get("communications.nope"))
    }

    @Test fun `every send or call needs approval on each call and a permission`() {
        val risky = CommsCatalog.ALL.filter { it.risk == CommsRisk.SEND || it.risk == CommsRisk.CALL }
        assertTrue(risky.isNotEmpty())
        risky.forEach {
            assertEquals(Approval.PER_CALL, it.approval, it.id)
            assertTrue(it.permissions.isNotEmpty(), it.id)
            assertTrue(it.needsGrant, it.id)
            assertNull(it.safeWhen, it.id)
        }
    }

    @Test fun `no capability that reaches a person or the owner's files is approval free`() {
        CommsCatalog.ALL.filter { it.id.contains("send") || it.id.contains("place_call") || it.id.contains("schedule") }
            .forEach { assertTrue(it.approval != Approval.NEVER, it.id) }
        assertEquals(Approval.OWNER_EVERY_TIME, cap("communications.list_shared_files").approval)
        assertEquals(Approval.OWNER_EVERY_TIME, cap("communications.set_auto_reply").approval)
    }

    @Test fun `drafting capabilities never carry a send permission`() {
        CommsCatalog.ALL.filter { it.risk == CommsRisk.DRAFT }.forEach {
            assertFalse(CommsPermission.SEND_MESSAGES in it.permissions, it.id)
            assertFalse(CommsPermission.SEND_ATTACHMENTS in it.permissions, it.id)
            assertFalse(CommsPermission.SEND_VOICE in it.permissions, it.id)
            assertEquals(Approval.NEVER, it.approval, it.id)
        }
    }

    @Test fun `only the stop capabilities skip the grant, and they need no permission or approval`() {
        val free = CommsCatalog.ALL.filter { !it.needsGrant }.map { it.id }.toSet()
        assertEquals(setOf("communications.pause_agent", "communications.cancel_job"), free)
        free.forEach {
            assertEquals(CommsRisk.SAFE, cap(it).risk, it)
            assertTrue(cap(it).permissions.isEmpty(), it)
            assertEquals(Approval.NEVER, cap(it).approval, it)
        }
    }

    @Test fun `every capability that needs a grant names at least one permission`() {
        CommsCatalog.ALL.filter { it.needsGrant }.forEach { assertTrue(it.permissions.isNotEmpty(), it.id) }
    }

    @Test fun `auto reply is safe only when it turns replies off`() {
        val c = cap("communications.set_auto_reply")
        val safe = assertNotNull(c.safeWhen)
        assertTrue(safe(mapOf("enabled" to "false")))
        assertFalse(safe(mapOf("enabled" to "true")))
        assertFalse(safe(emptyMap()))
        assertEquals(1, CommsCatalog.ALL.count { it.safeWhen != null })
    }

    @Test fun `target groups and enum values refer to declared arguments`() {
        CommsCatalog.ALL.forEach { c ->
            c.oneOf.flatten().forEach { assertTrue(it in c.args, "${c.id}: $it") }
            c.args.forEach { (n, s) ->
                if (s.type == "enum") assertTrue(!s.values.isNullOrEmpty(), "${c.id}.$n")
                assertTrue(s.type in setOf("string", "int", "bool", "enum"), "${c.id}.$n")
            }
        }
    }

    @Test fun `unknown arguments are rejected and required ones reported`() {
        val c = cap("communications.search_contacts")
        assertEquals(emptyList(), CommsCatalog.validate(c, mapOf("query" to "ann")))
        assertEquals(listOf("Unknown argument 'x'."), CommsCatalog.validate(c, mapOf("query" to "ann", "x" to "1")))
        assertEquals(listOf("Missing required argument 'query'."), CommsCatalog.validate(c, emptyMap()))
    }

    @Test fun `length boundary is inclusive`() {
        val c = cap("communications.search_contacts")
        assertEquals(emptyList(), CommsCatalog.validate(c, mapOf("query" to "a".repeat(100))))
        assertEquals(listOf("Argument 'query' is too long."), CommsCatalog.validate(c, mapOf("query" to "a".repeat(101))))
    }

    @Test fun `int bool and enum arguments are checked`() {
        val read = cap("communications.read_conversation")
        assertEquals(emptyList(), CommsCatalog.validate(read, mapOf("conversation" to "c1", "limit" to "0", "direction" to "any")))
        assertTrue(CommsCatalog.validate(read, mapOf("conversation" to "c1", "limit" to "-1")).single().contains("non-negative integer"))
        assertTrue(CommsCatalog.validate(read, mapOf("conversation" to "c1", "limit" to "ten")).single().contains("non-negative integer"))
        assertTrue(CommsCatalog.validate(read, mapOf("conversation" to "c1", "direction" to "sideways")).single().contains("one of in, out, any"))
        val auto = cap("communications.set_auto_reply")
        val ok = mapOf("conversation" to "c1", "bot_id" to "b", "enabled" to "true")
        assertEquals(emptyList(), CommsCatalog.validate(auto, ok))
        assertTrue(CommsCatalog.validate(auto, ok + ("enabled" to "yes")).single().contains("true or false"))
        assertTrue(CommsCatalog.validate(auto, ok + ("mode" to "everyone")).single().contains("one of manual"))
    }

    @Test fun `a send needs a recipient or a conversation but never both`() {
        val sms = cap("communications.send_sms")
        assertEquals(listOf("Provide one of: to or conversation."), CommsCatalog.validate(sms, mapOf("body" to "hi")))
        assertEquals(emptyList(), CommsCatalog.validate(sms, mapOf("body" to "hi", "to" to "5551234567")))
        assertEquals(emptyList(), CommsCatalog.validate(sms, mapOf("body" to "hi", "conversation" to "c1")))
        assertEquals(
            listOf("Give either 'to' or 'conversation', not both."),
            CommsCatalog.validate(sms, mapOf("body" to "hi", "to" to "5551234567", "conversation" to "c1")),
        )
    }

    @Test fun `a voice message needs audio or text as well as a target`() {
        val v = cap("communications.send_voice_message")
        assertEquals(listOf("Provide one of: audio_ref or text."), CommsCatalog.validate(v, mapOf("to" to "5551234567")))
        assertEquals(emptyList(), CommsCatalog.validate(v, mapOf("to" to "5551234567", "text" to "hello")))
    }

    @Test fun `targets name the recipient by its last ten digits and the conversation by id`() {
        assertEquals(setOf("to:5551234567"), CommsCatalog.targets(mapOf("to" to "+1 (555) 123-4567")))
        assertEquals(setOf("c:c1"), CommsCatalog.targets(mapOf("conversation" to "c1")))
        assertEquals(setOf("to:5551234567"), CommsCatalog.targets(mapOf("contact" to "555-123-4567")))
        assertEquals(emptySet(), CommsCatalog.targets(mapOf("body" to "x")))
    }

    @Test fun `digitsKey keeps short values as lowercase text`() {
        assertEquals("5551234567", CommsCatalog.digitsKey("+15551234567"))
        assertEquals("1234567", CommsCatalog.digitsKey("123-4567"))
        assertEquals("alice", CommsCatalog.digitsKey("  Alice "))
        assertEquals("123456", CommsCatalog.digitsKey("123456"))
    }
}

package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuditLogTest {
    @Test
    fun `records events up to capacity`() {
        val log = InMemoryAuditLog(capacity = 2)
        assertTrue(log.record(AuditEvent(AuditEventType.ACCESS_GRANTED, "a", "first")))
        assertTrue(log.record(AuditEvent(AuditEventType.ACCESS_GRANTED, "b", "second")))
        assertEquals(2, log.all().size)
    }

    @Test
    fun `fails closed once at capacity, rather than evicting the oldest entry`() {
        val log = InMemoryAuditLog(capacity = 1)
        assertTrue(log.record(AuditEvent(AuditEventType.ACCESS_GRANTED, "a", "kept")))
        assertFalse(log.record(AuditEvent(AuditEventType.ACCESS_GRANTED, "b", "rejected")))
        assertEquals(listOf("kept"), log.all().map { it.detail })
    }

    @Test
    fun `password token otp and card shapes are stripped before storage`() {
        val log = InMemoryAuditLog()
        log.record(
            AuditEvent(
                AuditEventType.ACCESS_GRANTED,
                "tool password=hunter2hunter2",
                "Bearer abcdefghijklmnopqrstuv verification code 482193 4111111111111111 cvv 123",
            ),
        )
        val stored = log.all().single()
        for (secret in listOf("hunter2hunter2", "abcdefghijklmnopqrstuv", "482193", "4111111111111111", "cvv 123")) {
            assertFalse(secret in stored.subject, "leaked $secret in subject: ${stored.subject}")
            assertFalse(secret in stored.detail, "leaked $secret in detail: ${stored.detail}")
        }
        assertTrue("[redacted]" in stored.subject || "[redacted]" in stored.detail)
    }
}

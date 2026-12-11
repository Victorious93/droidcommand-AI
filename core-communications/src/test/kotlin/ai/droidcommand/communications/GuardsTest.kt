package ai.droidcommand.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuardsTest {
    private class Clock(var now: Long = 1_000_000L) {
        operator fun invoke() = now
    }

    // ---- ReplayGuard ----

    @Test fun `a nonce is accepted once and refused on reuse by the same caller`() {
        val g = ReplayGuard(Clock()::invoke)
        assertTrue(g.firstUse("bots", "n1"))
        assertFalse(g.firstUse("bots", "n1"))
    }

    @Test fun `the same nonce from a different caller is a different nonce`() {
        val g = ReplayGuard(Clock()::invoke)
        assertTrue(g.firstUse("bots", "n1"))
        assertTrue(g.firstUse("sms", "n1"))
    }

    @Test fun `a nonce is forgotten once its window has passed`() {
        val c = Clock()
        val g = ReplayGuard(c::invoke, windowMs = 1_000)
        assertTrue(g.firstUse("bots", "n1"))
        c.now += 1_001
        assertTrue("expired entries are evicted, so the nonce counts as new", g.firstUse("bots", "n1"))
    }

    @Test fun `a nonce is still remembered at the edge of its window`() {
        val c = Clock()
        val g = ReplayGuard(c::invoke, windowMs = 1_000)
        assertTrue(g.firstUse("bots", "n1"))
        c.now += 1_000
        assertFalse(g.firstUse("bots", "n1"))
    }

    @Test fun `capacity evicts the oldest nonces first`() {
        val g = ReplayGuard(Clock()::invoke, capacity = 2)
        assertTrue(g.firstUse("c", "a"))
        assertTrue(g.firstUse("c", "b"))
        assertTrue(g.firstUse("c", "c"))
        assertTrue(g.firstUse("c", "d"))
        assertFalse("the newest entry is still remembered", g.firstUse("c", "d"))
        assertTrue("the oldest entry was pushed out by the capacity bound", g.firstUse("c", "a"))
    }

    @Test fun `a request stamped before the process started is flagged`() {
        val c = Clock(5_000)
        val g = ReplayGuard(c::invoke)
        assertTrue(g.predatesStart(4_999))
        assertFalse(g.predatesStart(5_000))
        assertFalse(g.predatesStart(5_001))
    }

    // ---- RateLimiter ----

    @Test fun `calls up to the limit pass and the next is refused`() {
        val r = RateLimiter(Clock()::invoke, perMinute = { 3 })
        repeat(3) { assertTrue(r.allow("bots", CommsRisk.SEND)) }
        assertFalse(r.allow("bots", CommsRisk.SEND))
    }

    @Test fun `a refused call does not count against the window`() {
        val c = Clock()
        val r = RateLimiter(c::invoke, perMinute = { 1 })
        assertTrue(r.allow("bots", CommsRisk.SEND))
        c.now += 30_000
        repeat(5) { assertFalse(r.allow("bots", CommsRisk.SEND)) }
        c.now += 30_000
        assertTrue("only the first, accepted call at t0 had to age out", r.allow("bots", CommsRisk.SEND))
    }

    @Test fun `the window slides at exactly sixty seconds`() {
        val c = Clock()
        val r = RateLimiter(c::invoke, perMinute = { 1 })
        assertTrue(r.allow("bots", CommsRisk.SEND))
        c.now += 59_999
        assertFalse(r.allow("bots", CommsRisk.SEND))
        c.now += 1
        assertTrue(r.allow("bots", CommsRisk.SEND))
    }

    @Test fun `callers and risk classes are limited independently`() {
        val r = RateLimiter(Clock()::invoke, perMinute = { 1 })
        assertTrue(r.allow("bots", CommsRisk.SEND))
        assertFalse(r.allow("bots", CommsRisk.SEND))
        assertTrue("another caller has its own budget", r.allow("sms", CommsRisk.SEND))
        assertTrue("another risk class has its own budget", r.allow("bots", CommsRisk.READ))
    }

    @Test fun `default limits are pinned per risk class`() {
        val expected = mapOf(
            CommsRisk.READ to 120,
            CommsRisk.DRAFT to 30,
            CommsRisk.WRITE to 30,
            CommsRisk.SEND to 10,
            CommsRisk.CALL to 10,
            CommsRisk.ADMIN to 10,
            CommsRisk.SAFE to 60,
        )
        assertEquals(CommsRisk.values().toSet(), expected.keys)
        expected.forEach { (risk, limit) -> assertEquals(limit, RateLimiter.defaultLimit(risk), risk.name) }
    }

    @Test fun `the default limiter stops a caller at the pinned send limit`() {
        val r = RateLimiter(Clock()::invoke)
        repeat(10) { assertTrue(r.allow("bots", CommsRisk.SEND)) }
        assertFalse(r.allow("bots", CommsRisk.SEND))
    }

    // ---- KillSwitch ----

    @Test fun `the kill switch starts as configured and reports each persisted change`() {
        val saved = mutableListOf<Boolean>()
        val k = KillSwitch({ saved += it })
        assertFalse(k.engaged)
        k.engage()
        assertTrue(k.engaged)
        k.release()
        assertFalse(k.engaged)
        assertEquals(listOf(true, false), saved)
        assertTrue(KillSwitch(initial = true).engaged)
    }
}

package ai.droidcommand.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadingSpeedTest {
    @Test
    fun `no estimate before the first measured reply`() {
        assertNull(ReadingSpeed().secondsLeft(500))
    }

    @Test
    fun `estimate rounds up from the measured speed and is at least one second`() {
        val speed = ReadingSpeed()
        speed.record(estimatedTokens = 1_000, elapsedMillis = 4_000) // 250 tokens a second
        assertEquals(4, speed.secondsLeft(1_000))
        assertEquals(3, speed.secondsLeft(510))
        assertEquals(1, speed.secondsLeft(1))
        assertNull(speed.secondsLeft(0))
    }

    @Test
    fun `nonsense measurements are ignored and the newest one wins`() {
        val speed = ReadingSpeed()
        speed.record(0, 100)
        speed.record(100, 0)
        assertNull(speed.secondsLeft(100))
        speed.record(100, 1_000)
        speed.record(100, 10_000)
        assertEquals(10, speed.secondsLeft(100))
    }

    @Test
    fun `estimate is capped at an hour`() {
        val speed = ReadingSpeed()
        speed.record(1, 1_000_000)
        assertEquals(3_600, speed.secondsLeft(1_000))
    }
}

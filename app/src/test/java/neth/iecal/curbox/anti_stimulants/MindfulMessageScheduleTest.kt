package neth.iecal.curbox.anti_stimulants

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MindfulMessageScheduleTest {
    @Test
    fun firstGapIsFiveToTenMinutes() {
        assertEquals(300_000L to 600_000L, MindfulMessageSchedule.gapBand(0))
        // The first message of a visit is the fixed five minutes, not a band.
        assertEquals(300_000L, MindfulMessageSchedule.OPEN_DELAY_MS)
        repeat(50) {
            val g = MindfulMessageSchedule.nextGapMs(0, Random(it))
            assertTrue(g in 300_000L..600_000L)
        }
    }

    @Test
    fun bandShrinksAndStopsAtFloor() {
        var previousHigh = Long.MAX_VALUE
        for (n in 0..20) {
            val (low, high) = MindfulMessageSchedule.gapBand(n)
            assertTrue(high <= previousHigh)
            assertTrue(low >= MindfulMessageSchedule.FLOOR_LOW_MS)
            previousHigh = high
        }
        assertEquals(45_000L to 90_000L, MindfulMessageSchedule.gapBand(30))
    }

    @Test
    fun gapsAreNotFixed() {
        val gaps = (0 until 20).map { MindfulMessageSchedule.nextGapMs(10, Random(it)) }.toSet()
        assertTrue(gaps.size > 5)
    }
}

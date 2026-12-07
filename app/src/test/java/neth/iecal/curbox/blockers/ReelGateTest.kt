package neth.iecal.curbox.blockers

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "active=false" was the whole answer the report gave, and it cannot be read: a master switch he turned
 * off, a temporary disable, and a clock outside his hours all produce it, and each is fixed in a
 * different place. These tests pin the words that tell them apart.
 */
class ReelGateTest {

    private val now = 1_700_000_000_000L

    @Test
    fun theMasterSwitchIsNamedAsTheReason() {
        val text = describeReelGate(
            isActive = false,
            temporarilyDisabledUntilMs = 0L,
            nowMs = now,
            scheduleLabel = "every day 00:00-24:00",
            windowStartMs = now,
            windowEndMs = now + 3_600_000L,
            countLimit = 0,
            usageLimitMinutes = 0
        )

        assertTrue(text, text.contains("master switch is off"))
        assertTrue(text, text.contains("no hour is consulted"))
    }

    @Test
    fun aClockOutsideTheHoursNamesTheHoursItCompared() {
        val text = describeReelGate(
            isActive = true,
            temporarilyDisabledUntilMs = 0L,
            nowMs = now,
            scheduleLabel = "every day 09:00-17:00",
            windowStartMs = null,
            windowEndMs = null,
            countLimit = 0,
            usageLimitMinutes = 0
        )

        assertTrue(text, text.contains("outside its active hours"))
        assertTrue(text, text.contains("every day 09:00-17:00"))
    }

    @Test
    fun insideTheHoursWithNoLimitSaysAReelIsBlockedOnOpen() {
        val text = describeReelGate(
            isActive = true,
            temporarilyDisabledUntilMs = 0L,
            nowMs = now,
            scheduleLabel = "every day 00:00-24:00",
            windowStartMs = now - 60_000L,
            windowEndMs = now + 3_600_000L,
            countLimit = 0,
            usageLimitMinutes = 0
        )

        assertTrue(text, text.contains("inside its active hours"))
        assertTrue(text, text.contains("blocked as soon as it opens"))
    }

    @Test
    fun theLimitsAreNamedWhenTheyAreWhatDecides() {
        val text = describeReelGate(
            isActive = true,
            temporarilyDisabledUntilMs = 0L,
            nowMs = now,
            scheduleLabel = "every day 00:00-24:00",
            windowStartMs = now - 60_000L,
            windowEndMs = now + 3_600_000L,
            countLimit = 40,
            usageLimitMinutes = 30
        )

        assertTrue(text, text.contains("40 reels"))
        assertTrue(text, text.contains("30 minutes"))
    }

    @Test
    fun aTemporaryDisableIsNamedRatherThanLookingLikeAnOffSwitch() {
        val text = describeReelGate(
            isActive = true,
            temporarilyDisabledUntilMs = now + 900_000L,
            nowMs = now,
            scheduleLabel = "every day 00:00-24:00",
            windowStartMs = now,
            windowEndMs = now + 3_600_000L,
            countLimit = 0,
            usageLimitMinutes = 0
        )

        assertTrue(text, text.contains("temporarily disabled until"))
    }

    @Test
    fun theStoredHoursArePrintedTheWayHeSetThem() {
        val allDay = describeSchedule(
            neth.iecal.curbox.data.models.ReelTimeConfig.allDay()
        )
        assertTrue(allDay, allDay.contains("00:00-24:00"))

        val none = describeSchedule(null)
        assertTrue(none, none.contains("no schedule is stored"))
    }
}

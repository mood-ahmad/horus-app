package neth.iecal.curbox.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The flicker he reported is a shape in the notification log: a cancel of an id followed a couple
 * of milliseconds later by a post of the same id, over and over. These tests hold the checker to
 * that shape, so a log that is clean can be told apart from one that only looks clean.
 */
class NotifLogCheckTest {

    private fun cancel(at: String, id: Int = 1001) =
        "$at  cancel     id=$id tag=- ch=TimerNotificationChannel imp=2 " +
            "site=TimerNotification.dismiss[app_blocker:restart]"

    private fun post(at: String, id: Int = 1001) =
        "$at  post       id=$id tag=- ch=TimerNotificationChannel imp=2 " +
            "site=TimerNotification.show[app_blocker] title=الاستخدام المتبقي قبل الحجب"

    @Test
    fun aCancelFollowedByAPostOfTheSameIdIsAFlicker() {
        val lines = listOf(post("14:31:07.414"), cancel("14:31:07.412"))

        assertEquals(1, NotifLogCheck.flickerPairs(lines).size)
    }

    @Test
    fun aPostSecondsAfterACancelIsAnEndAndAStartNotAFlicker() {
        val lines = listOf(post("14:31:12.400"), cancel("14:31:07.412"))

        assertTrue(NotifLogCheck.flickerPairs(lines).isEmpty())
    }

    @Test
    fun aPostThenACancelIsTheTimerEnding() {
        val lines = listOf(cancel("14:31:07.414"), post("14:31:07.000"))

        assertTrue(NotifLogCheck.flickerPairs(lines).isEmpty())
    }

    @Test
    fun twoDifferentIdsAreNotAPair() {
        val lines = listOf(post("14:31:07.414", id = 1003), cancel("14:31:07.412", id = 1001))

        assertTrue(NotifLogCheck.flickerPairs(lines).isEmpty())
    }

    @Test
    fun theNewestFirstOrderOfTheLogScreenIsReadCorrectly() {
        // NotifLog.lines() hands the screen newest first, which is how the pairs were reported.
        val lines = listOf(
            post("14:31:07.414"),
            cancel("14:31:07.412"),
            post("14:31:06.100"),
            cancel("14:31:06.098")
        )

        assertEquals(2, NotifLogCheck.flickerPairs(lines).size)
    }

    @Test
    fun repeatedPostsInsideOneSecondAreABurst() {
        val lines = listOf(
            post("14:31:07.412"),
            post("14:31:07.208"),
            post("14:31:07.004")
        )

        assertEquals(1, NotifLogCheck.postBursts(lines).size)
    }

    @Test
    fun aCountdownThatPostsOnceASecondIsClean() {
        val lines = listOf(
            post("14:31:09.002"),
            post("14:31:08.001"),
            post("14:31:07.000")
        )

        assertTrue(NotifLogCheck.postBursts(lines).isEmpty())
    }

    @Test
    fun notesAndForegroundLinesAreIgnored() {
        val lines = listOf(
            "14:31:07.500  note        id=- tag=- ch=- imp=- site=count pkg=com.instagram.android today=17",
            "14:31:07.400  foreground  id=7420 tag=- ch=BlockingServiceChannel imp=2 site=BaseBlockingService.startForeground",
            post("14:31:07.414")
        )

        assertTrue(NotifLogCheck.flickerPairs(lines).isEmpty())
        assertTrue(NotifLogCheck.postBursts(lines).isEmpty())
    }

    @Test
    fun anEmptyLogIsClean() {
        assertTrue(NotifLogCheck.flickerPairs(emptyList()).isEmpty())
        assertTrue(NotifLogCheck.postBursts(emptyList()).isEmpty())
    }
}

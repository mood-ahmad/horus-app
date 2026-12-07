package neth.iecal.curbox.blockers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One page may only count once. These pin the rule that lets the script path leave a page alone
 * when the swipe path has just counted it, without swallowing a page the swipe path never saw.
 */
class SwipePathAgreementTest {

    private val page = "mohamad_ahmad\nthis is the caption of the short I am watching"

    @Test
    fun theSamePageSeenByBothPathsIsCountedOnce() {
        assertTrue(
            SwipePathAgreement.alreadyCountedBySwipe(
                swipeText = page,
                swipeAt = 1_000L,
                pageText = page,
                now = 1_250L
            )
        )
    }

    @Test
    fun whitespaceAndLineBreaksDoNotMakeItANewPage() {
        assertTrue(
            SwipePathAgreement.alreadyCountedBySwipe(
                swipeText = "mohamad_ahmad\n\nthis is the caption  of the short I am watching ",
                swipeAt = 1_000L,
                pageText = page,
                now = 1_400L
            )
        )
    }

    @Test
    fun aDifferentPageRightAfterASwipeStillCounts() {
        assertFalse(
            SwipePathAgreement.alreadyCountedBySwipe(
                swipeText = page,
                swipeAt = 1_000L,
                pageText = "another_account\nan entirely different short, with its own words in it",
                now = 1_250L
            )
        )
    }

    @Test
    fun aPageArrivingLongAfterTheSwipeIsNotTheSameArrival() {
        assertFalse(
            SwipePathAgreement.alreadyCountedBySwipe(
                swipeText = page,
                swipeAt = 1_000L,
                pageText = page,
                now = 1_000L + SwipePathAgreement.WINDOW_MS + 1
            )
        )
    }

    @Test
    fun withNoSwipeCountTheScriptPathAlwaysCounts() {
        assertFalse(
            SwipePathAgreement.alreadyCountedBySwipe(
                swipeText = null,
                swipeAt = null,
                pageText = page,
                now = 1_250L
            )
        )
    }

    @Test
    fun aBlankReadNeverMatches() {
        assertFalse(SwipePathAgreement.samePage("", page))
        assertFalse(SwipePathAgreement.samePage(page, "   "))
        assertFalse(SwipePathAgreement.samePage("moh", "mohamad_ahmad\nsomething else entirely"))
    }
}

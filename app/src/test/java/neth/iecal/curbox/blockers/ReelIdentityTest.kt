package neth.iecal.curbox.blockers

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Two consecutive reels that look the same must still count as two when the pages have positions.
 *
 * A reel limit never tripping is what sent us looking at the counter: Instagram's comparator is the
 * author, the caption and the counts, so two reels from one account with no caption and no counts
 * compared equal, the second was taken for the first read again, and the limit was never reached.
 */
class ReelIdentityTest {

    private val noTextChange: (String, String) -> Boolean = { _, _ -> false }
    private val anyTextChange: (String, String) -> Boolean = { _, _ -> true }

    @Test
    fun theSameTextOnTwoDifferentPagesCountsAsTwoReels() {
        val first = ReelIdentity(index = 4, author = "@same", text = "@same")
        val second = ReelIdentity(index = 5, author = "@same", text = "@same")

        val verdict = compareReelIdentity(first, second, noTextChange)

        assertEquals(ReelChange.NEW, verdict.change)
        assertEquals("index", verdict.decidedBy)
    }

    @Test
    fun theSamePageReadAgainDoesNotCount() {
        val first = ReelIdentity(index = 4, author = "@same", text = "@same")
        val again = ReelIdentity(index = 4, author = "@same", text = "@same")

        val verdict = compareReelIdentity(first, again, anyTextChange)

        assertEquals(ReelChange.SAME, verdict.change)
        assertEquals("index", verdict.decidedBy)
    }

    @Test
    fun withoutAPositionTheSameTextIsReportedAsAmbiguousRatherThanCountedOrDropped() {
        val first = ReelIdentity(index = null, author = "@same", text = "@same")
        val second = ReelIdentity(index = null, author = "@same", text = "@same")

        val verdict = compareReelIdentity(first, second, anyTextChange)

        assertEquals(ReelChange.AMBIGUOUS, verdict.change)
        assertEquals("none", verdict.decidedBy)
    }

    @Test
    fun withoutAPositionADifferentTextDecides() {
        val first = ReelIdentity(index = null, author = "@one", text = "@one\nfirst reel")
        val second = ReelIdentity(index = null, author = "@two", text = "@two\nsecond reel")

        val verdict = compareReelIdentity(first, second, anyTextChange)

        assertEquals(ReelChange.NEW, verdict.change)
        assertEquals("text", verdict.decidedBy)
    }

    @Test
    fun aPagerThatReusesOneRowIsSeparatedByItsText() {
        val first = ReelIdentity(index = 0, author = "@one", text = "@one\nfirst reel")
        val second = ReelIdentity(index = 0, author = "@two", text = "@two\nsecond reel")

        val verdict = compareReelIdentity(first, second, anyTextChange)

        assertEquals(ReelChange.NEW, verdict.change)
        assertEquals("text", verdict.decidedBy)
    }

    @Test
    fun theFirstReelOfASessionCounts() {
        val verdict = compareReelIdentity(null, ReelIdentity(index = 0, author = "@one", text = "@one"), noTextChange)

        assertEquals(ReelChange.NEW, verdict.change)
        assertEquals("first", verdict.decidedBy)
    }
}

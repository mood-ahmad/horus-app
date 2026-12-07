package neth.iecal.curbox.blockers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A reel pager advances vertically. A horizontal scroll on the same surface is a tab change, and the
 * reported range of a pager is the visible range, not a number of pages swiped.
 */
class PagerMotionTest {

    @Test
    fun aVerticalSwipeAdvances() {
        assertTrue(PagerMotion.isVertical(0, 400))
        assertTrue(PagerMotion.isVertical(0, -400))
    }

    @Test
    fun aHorizontalSwipeDoesNot() {
        assertFalse(PagerMotion.isVertical(500, 20))
        assertFalse(PagerMotion.isVertical(-500, -20))
    }

    @Test
    fun aScrollWithNoDeltasIsNotRejected() {
        assertTrue("a RecyclerView can report a scroll without deltas", PagerMotion.isVertical(0, 0))
    }
}

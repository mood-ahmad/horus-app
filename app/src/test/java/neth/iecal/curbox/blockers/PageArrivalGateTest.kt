package neth.iecal.curbox.blockers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One page, one count, whichever path saw it.
 *
 * The pager path, the script path and the unnameable-page path all read the same arrival, and before
 * this gate each of them could count it: one swipe on YouTube could add two. The gate is also what
 * lets the three-second window go, so these cases are the replacement for it.
 */
class PageArrivalGateTest {

    @Test
    fun beforeAnyScrollEveryCountGoesThrough() {
        val gate = PageArrivalGate()
        assertTrue("nothing is armed yet, so the app's own identity decides", gate.claim())
        assertTrue("and again: an app that never reports a scroll is left alone", gate.claim())
    }

    @Test
    fun oneScrollCountsOnePageEvenWhenTwoPathsReadIt() {
        val gate = PageArrivalGate()
        gate.onScroll()
        assertTrue("the first path to read the page counts it", gate.claim())
        assertFalse("the second path read the same page, so it must not count", gate.claim())
    }

    @Test
    fun theNextScrollCountsTheNextPage() {
        val gate = PageArrivalGate()
        repeat(5) {
            gate.onScroll()
            assertTrue("scroll $it reveals a page", gate.claim())
            assertFalse("and that page counts once", gate.claim())
        }
    }

    @Test
    fun aSessionStartsUnarmedAgain() {
        val gate = PageArrivalGate()
        gate.onScroll()
        gate.claim()
        gate.reset()
        assertTrue("a new session has nothing to compare against", gate.claim())
        gate.onScroll()
        assertTrue("and the first scroll of the session counts", gate.claim())
        assertFalse(gate.claim())
    }

    @Test
    fun aSecondScrollBeforeACountIsStillOneArrival() {
        val gate = PageArrivalGate()
        gate.onScroll()
        gate.onScroll()
        assertTrue(gate.claim())
        assertFalse("two scroll events for one page are still one page", gate.claim())
    }
}

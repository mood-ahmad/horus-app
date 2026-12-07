package neth.iecal.curbox.blockers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A count is trusted only when the event that produced it came from the window the app draws in.
 *
 * This is the part of AwayDoomscrollin's rule that does the work: the window ids have to agree. The
 * 1.5 seconds beside it is only how long a read stays fresh, and a timer alone would still let our own
 * overlay or a comment sheet feed an event into the count.
 */
class WindowAgreementTest {

    @Test
    fun theSameWindowAgrees() {
        assertTrue(WindowAgreement.sameWindow(42, 42))
    }

    @Test
    fun aCountFromAnotherWindowIsRefused() {
        assertFalse("the event came from a different window than the app", WindowAgreement.sameWindow(42, 7))
    }

    @Test
    fun anUnknownWindowIsNotADisagreement() {
        assertTrue("the service could not name the event's window", WindowAgreement.sameWindow(-1, 42))
        assertTrue("the service could not name the app's window", WindowAgreement.sameWindow(42, -1))
        assertTrue(WindowAgreement.sameWindow(-1, -1))
    }
}

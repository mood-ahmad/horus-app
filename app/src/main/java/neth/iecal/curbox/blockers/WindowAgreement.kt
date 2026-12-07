package neth.iecal.curbox.blockers

/**
 * A page counts only when the event that produced it came from the window the app is drawing in.
 *
 * This is the rule taken from AwayDoomscrollin's InstagramReelsIdentity: an event is trusted when the
 * window it came from is the window that was verified and the window in front. What does the work
 * there is the window identity, not the 1.5 seconds next to it; a timer alone would still let our own
 * drawing, the keyboard or a comment sheet feed an event into the count.
 *
 * It cannot separate two of our own paths, because both of them read the same app window. That is
 * what [PageArrivalGate] is for. This one is about a count arriving from somewhere else entirely.
 */
object WindowAgreement {

    /**
     * Both ids unknown is not a disagreement: it means the service could not tell, and refusing the
     * count then would silence the counter on a phone that never reports window ids.
     */
    fun sameWindow(eventWindowId: Int, appWindowId: Int): Boolean {
        if (eventWindowId < 0 || appWindowId < 0) return true
        return eventWindowId == appWindowId
    }
}

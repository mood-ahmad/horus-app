package neth.iecal.curbox.blockers

/**
 * One page counts once, whichever path saw it.
 *
 * A page arrives when he scrolls. Several paths read the same arrival: the pager we know by view id
 * counts the swipe, the app's own script counts the page from its text, and a page the detector
 * cannot name is counted from the scroll alone. Each of them could count it, which is how one swipe
 * on YouTube could add two, and the only thing holding them apart was a three-second window that
 * every path had to stay in step with.
 *
 * There is no timer here on purpose. A scroll opens one arrival, the first path to count closes it,
 * and a second read of the same page is refused until he scrolls again. An arrival ends because it
 * was counted, not because it expired, so no two paths can disagree about how long a page lasts.
 *
 * An app that never reports a scroll is left alone: nothing is armed to compare against, so its
 * counts go through exactly as they did before.
 */
class PageArrivalGate {

    private var armed = false
    private var open = false

    /** A scroll arrived: whatever is on screen now is a page he moved to. */
    fun onScroll() {
        armed = true
        open = true
    }

    /** True once per arrival, and never twice for the same scroll. */
    fun claim(): Boolean {
        if (!armed) return true
        if (!open) return false
        open = false
        return true
    }

    /** A new session starts with nothing scrolled and nothing armed. */
    fun reset() {
        armed = false
        open = false
    }
}

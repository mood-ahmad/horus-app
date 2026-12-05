package neth.iecal.curbox.blockers

/**
 * Decides, from a stream of observations, whether a package is currently showing a short-video
 * pager. It looks at behaviour only: a full-screen window, a full-size pager, and sustained vertical
 * paging where the page content is replaced each time. It has no knowledge of any app's layout or
 * language, and no Android dependencies, so it is unit tested directly.
 *
 * One engine instance exists per package. The blocker, the counter and the usage tracker all read
 * the same output, so they cannot disagree about what counts as a reel.
 */
class ReelBehaviorEngine(
    /** Pages needed before the engine trusts itself. A learned signature lowers it to one. */
    private val pagesToConfirm: Int = 3,
    /** Floor between two counted pages, so one fast swipe cannot count twice. */
    private val minPageGapMs: Long = 350L,
    /**
     * How long after a scroll event a page change is still credited to that swipe. Reel pagers report
     * the scroll before the new page has drawn its text, and content can settle for a while, so this
     * has to be generous.
     */
    private val pendingWindowMs: Long = 4000L,
    private val idleResetMs: Long = 10 * 60_000L
) {

    data class Observation(
        val nowMs: Long,
        val isScrollEvent: Boolean,
        /** False when the event reports a horizontal scroll, which is not reel paging. */
        val isVertical: Boolean,
        val fullScreen: Boolean,
        val pagerVisible: Boolean,
        /** Words from the visible pager content. Empty when the page has no readable text. */
        val words: Set<String>,
        /** Page index reported by the scroll event, or -1 when unknown. */
        val index: Int
    )

    data class Output(
        val active: Boolean,
        val comparator: String?,
        val justConfirmed: Boolean = false,
        /**
         * Pages the engine paged through while it was still unconfirmed. Only the output that
         * confirms carries it, so a caller counting reels can credit them instead of silently
         * losing the first pages of every session.
         */
        val pagesBeforeConfirm: Int = 0,
        /** Carried through for the in-app diagnostics report. */
        val fullScreen: Boolean = false,
        val pagerFound: Boolean = false,
        val wordCount: Int = 0,
        val streak: Int = 0
    )

    /** Set by the caller when an on-device learned signature matches the current pager. */
    var learnedMatch: Boolean = false

    private var lastWords: Set<String>? = null
    private var lastIndex = -1
    private var pendingScrollAt = 0L
    private var lastPageAt = 0L
    private var streak = 0
    private var pageSerial = 0

    /**
     * Bumped every time the engine starts over, and part of the comparator token. Without it the
     * token restarts at page one in every session, and a caller deduplicating on the token drops the
     * later session's first pages as repeats.
     */
    private var sessionSerial = 1

    var isActive = false
        private set

    fun reset() {
        sessionSerial++
        lastWords = null
        lastIndex = -1
        pendingScrollAt = 0L
        lastPageAt = 0L
        streak = 0
        pageSerial = 0
        isActive = false
    }

    fun observe(o: Observation): Output {
        if (!o.fullScreen || !o.pagerVisible) {
            reset()
            return Output(
                active = false,
                comparator = null,
                fullScreen = o.fullScreen,
                pagerFound = o.pagerVisible,
                wordCount = o.words.size
            )
        }
        if (isActive && o.nowMs - lastPageAt > idleResetMs) reset()

        if (o.isScrollEvent && o.isVertical) pendingScrollAt = o.nowMs

        var justConfirmed = false
        var pagesBeforeConfirm = 0
        val previous = lastWords
        if (previous == null) {
            lastWords = o.words
            lastIndex = o.index
        } else {
            val recentScroll = pendingScrollAt != 0L && o.nowMs - pendingScrollAt <= pendingWindowMs
            // The pager can report the new page without any scroll event reaching us, so a moved
            // index is a page change on its own.
            val indexMoved = o.index >= 0 && lastIndex >= 0 && o.index != lastIndex
            if (
                (recentScroll || indexMoved) &&
                (lastPageAt == 0L || o.nowMs - lastPageAt >= minPageGapMs) &&
                pageChanged(previous, o)
            ) {
                // A long watch before the next swipe is the normal way people use a reel pager, so a
                // long gap no longer breaks the streak; leaving the pager or idling does.
                streak++
                pageSerial++
                lastPageAt = o.nowMs
                lastWords = o.words
                lastIndex = o.index
                pendingScrollAt = 0L
                val needed = if (learnedMatch) 1 else pagesToConfirm
                if (!isActive && streak >= needed) {
                    isActive = true
                    justConfirmed = true
                    pagesBeforeConfirm = pageSerial
                }
            }
        }
        return Output(
            active = isActive,
            comparator = if (isActive) "page:$sessionSerial:$pageSerial" else null,
            justConfirmed = justConfirmed,
            pagesBeforeConfirm = pagesBeforeConfirm,
            fullScreen = o.fullScreen,
            pagerFound = o.pagerVisible,
            wordCount = o.words.size,
            streak = streak
        )
    }

    private fun pageChanged(previous: Set<String>, o: Observation): Boolean {
        if (o.index >= 0 && lastIndex >= 0 && o.index != lastIndex) return true
        if (previous.isEmpty() && o.words.isEmpty()) return false
        return distance(previous, o.words) >= 0.5
    }

    companion object {
        /** Jaccard distance: 0 for identical word sets, 1 for disjoint ones. */
        fun distance(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() && b.isEmpty()) return 0.0
            val union = a.size + b.size - a.intersect(b).size
            if (union == 0) return 0.0
            return 1.0 - a.intersect(b).size.toDouble() / union
        }
    }
}

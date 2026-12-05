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
    private val minPageGapMs: Long = 350L,
    private val pendingWindowMs: Long = 1500L,
    private val maxStreakGapMs: Long = 60_000L,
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

    data class Output(val active: Boolean, val comparator: String?, val justConfirmed: Boolean = false)

    /** Set by the caller when an on-device learned signature matches the current pager. */
    var learnedMatch: Boolean = false

    private var lastWords: Set<String>? = null
    private var lastIndex = -1
    private var pendingScrollAt = 0L
    private var lastPageAt = 0L
    private var streak = 0
    private var pageSerial = 0
    var isActive = false
        private set

    fun reset() {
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
            return Output(false, null)
        }
        if (isActive && o.nowMs - lastPageAt > idleResetMs) reset()

        if (o.isScrollEvent && o.isVertical) pendingScrollAt = o.nowMs

        var justConfirmed = false
        val previous = lastWords
        if (previous == null) {
            lastWords = o.words
            lastIndex = o.index
        } else {
            val pending = pendingScrollAt != 0L && o.nowMs - pendingScrollAt <= pendingWindowMs
            if (pending && (lastPageAt == 0L || o.nowMs - lastPageAt >= minPageGapMs) && pageChanged(previous, o)) {
                streak = if (lastPageAt != 0L && o.nowMs - lastPageAt > maxStreakGapMs) 1 else streak + 1
                pageSerial++
                lastPageAt = o.nowMs
                lastWords = o.words
                lastIndex = o.index
                pendingScrollAt = 0L
                val needed = if (learnedMatch) 1 else pagesToConfirm
                if (!isActive && streak >= needed) {
                    isActive = true
                    justConfirmed = true
                }
            }
        }
        return Output(isActive, if (isActive) "page:$pageSerial" else null, justConfirmed)
    }

    private fun pageChanged(previous: Set<String>, o: Observation): Boolean {
        if (previous.isEmpty() && o.words.isEmpty()) {
            return o.index >= 0 && o.index != lastIndex
        }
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

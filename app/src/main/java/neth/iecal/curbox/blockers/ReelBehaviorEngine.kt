package neth.iecal.curbox.blockers

/**
 * Decides, from a stream of observations, whether a package is currently showing a short-video
 * pager. It looks at behaviour only: a full-screen window, a full-size pager, and vertical paging
 * where the page content is replaced. It has no knowledge of any app's layout or language, and no
 * Android dependencies, so it is unit tested directly.
 *
 * One engine instance exists per package. The blocker, the counter and the usage tracker all read
 * the same output, so they cannot disagree about what counts as a reel.
 *
 * [Output.pageAdvanced] is the counter's signal and is deliberately independent of the three-page
 * confirmation gate: one swipe is one page, from the first one, while the gate keeps the blocker
 * from acting on a single ambiguous screen.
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
    private val idleResetMs: Long = 10 * 60_000L,
    /**
     * Failed observations in a row before the engine starts over. One is usually a transient during
     * the swipe animation, and resetting on it threw away the streak and silenced the counter.
     */
    private val missesToReset: Int = 3,
    /** ...or this long away from the pager, whichever comes first. */
    private val awayResetMs: Long = 2_000L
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
        val index: Int,
        /** Signed vertical scroll the event reported, 0 when the app did not say. Diagnostics only. */
        val scrollDeltaY: Int = 0
    )

    data class Output(
        val active: Boolean,
        val comparator: String?,
        val justConfirmed: Boolean = false,
        /**
         * Pages the engine paged through while it was still unconfirmed. Only the output that
         * confirms carries it. Kept for diagnostics: the counter no longer credits these, it counts
         * every page as it happens.
         */
        val pagesBeforeConfirm: Int = 0,
        /** True when this observation moved the pager to a new page. One swipe, one page. */
        val pageAdvanced: Boolean = false,
        /** Which signal decided it: "index", "scroll+text" or "none". */
        val signal: String = "none",
        /** Word distance between the last page and this one, 0 for identical, 1 for disjoint. */
        val distance: Double = 0.0,
        /** Page index this observation reported, -1 when the app did not say. */
        val index: Int = -1,
        /** Monotonic page number inside the current session. */
        val pageSerial: Int = 0,
        /** Carried through for the in-app diagnostics report. */
        val fullScreen: Boolean = false,
        val pagerFound: Boolean = false,
        val wordCount: Int = 0,
        val streak: Int = 0,
        /** Signed vertical scroll reported by the event, 0 when the app did not say. Diagnostics. */
        val scrollDeltaY: Int = 0
    )

    /** Set by the caller when an on-device learned signature matches the current pager. */
    var learnedMatch: Boolean = false

    private var lastWords: Set<String>? = null
    private var lastIndex = -1
    private var pendingScrollAt = 0L
    private var lastPageAt = 0L
    private var streak = 0
    private var pageSerial = 0
    private var misses = 0
    private var lastPagerAtMs = 0L

    /**
     * The pages already counted in this session. Swiping back to a reel he has already watched must
     * not increment, and coming forward again over ground he has already covered must not either, so
     * a page that is already here is never counted twice. Whichever evidence the app gives decides
     * which set is used: the pager index where there is one, the page's own words where there is not.
     */
    private val countedIndexes = LinkedHashSet<Int>()
    private val countedPageKeys = LinkedHashSet<Int>()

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
        misses = 0
        lastPagerAtMs = 0L
        countedIndexes.clear()
        countedPageKeys.clear()
        isActive = false
    }

    fun observe(o: Observation): Output {
        if (!o.fullScreen || !o.pagerVisible) {
            misses++
            val awayLong = lastPagerAtMs != 0L && o.nowMs - lastPagerAtMs > awayResetMs
            if (misses >= missesToReset || awayLong) reset()
            return Output(
                active = false,
                comparator = null,
                fullScreen = o.fullScreen,
                pagerFound = o.pagerVisible,
                wordCount = o.words.size,
                index = o.index,
                scrollDeltaY = o.scrollDeltaY
            )
        }
        misses = 0
        lastPagerAtMs = o.nowMs
        if (isActive && o.nowMs - lastPageAt > idleResetMs) reset()

        if (o.isScrollEvent && o.isVertical) pendingScrollAt = o.nowMs

        var justConfirmed = false
        var pagesBeforeConfirm = 0
        var pageAdvanced = false
        var signal = "none"
        var distance = 0.0
        val previous = lastWords
        if (previous == null) {
            lastWords = o.words
            lastIndex = o.index
        } else {
            distance = distance(previous, o.words)
            val recentScroll = pendingScrollAt != 0L && o.nowMs - pendingScrollAt <= pendingWindowMs
            // The pager can report the new page without any scroll event reaching us, so a moved
            // index is a page change on its own.
            val indexKnown = o.index >= 0 && lastIndex >= 0
            val indexMoved = indexKnown && o.index != lastIndex
            val backwards = indexKnown && o.index < lastIndex
            val bothEmpty = previous.isEmpty() && o.words.isEmpty()
            val wordsChanged = !bothEmpty && distance >= PAGE_DISTANCE
            val gapOk = lastPageAt == 0L || o.nowMs - lastPageAt >= minPageGapMs
            val pageChanged = indexMoved || (recentScroll && wordsChanged)
            // A page with no readable text has no fingerprint, so it is never treated as a repeat.
            val pageFingerprint = if (o.words.isEmpty()) 0 else fingerprint(o.words)

            if (pageChanged && !backwards) {
                // Only forward counts. A page he has already been on in this session is not a new
                // page: swiping back to a reel he has watched, then forward over ground he has
                // already covered, must not increment either.
                val alreadyCounted = if (indexMoved) {
                    countedIndexes.contains(o.index)
                } else {
                    pageFingerprint != 0 && countedPageKeys.contains(pageFingerprint)
                }
                if (gapOk && !alreadyCounted) {
                    // A long watch before the next swipe is the normal way people use a reel pager, so a
                    // long gap no longer breaks the streak; leaving the pager or idling does.
                    streak++
                    pageSerial++
                    pageAdvanced = true
                    signal = if (indexMoved) "index" else "scroll+text"
                    lastPageAt = o.nowMs
                    if (indexMoved) remember(countedIndexes, o.index)
                    if (pageFingerprint != 0) remember(countedPageKeys, pageFingerprint)
                    val needed = if (learnedMatch) 1 else pagesToConfirm
                    if (!isActive && streak >= needed) {
                        isActive = true
                        justConfirmed = true
                        pagesBeforeConfirm = pageSerial
                    }
                } else if (gapOk) {
                    signal = if (indexMoved) "index-repeat" else "scroll+text-repeat"
                }
                lastWords = o.words
                lastIndex = o.index
                pendingScrollAt = 0L
            } else if (pageChanged) {
                // He moved back to a page he had already passed. The engine follows him, so the next
                // forward move is measured from where he actually is, but nothing is counted.
                signal = "index-back"
                lastWords = o.words
                lastIndex = o.index
                pendingScrollAt = 0L
            }
        }
        return Output(
            active = isActive,
            comparator = if (isActive) "page:$sessionSerial:$pageSerial" else null,
            justConfirmed = justConfirmed,
            pagesBeforeConfirm = pagesBeforeConfirm,
            pageAdvanced = pageAdvanced,
            signal = signal,
            distance = distance,
            index = o.index,
            pageSerial = pageSerial,
            fullScreen = o.fullScreen,
            pagerFound = o.pagerVisible,
            wordCount = o.words.size,
            streak = streak,
            scrollDeltaY = o.scrollDeltaY
        )
    }

    /** Identity of a page's content: the words on it, order independent. */
    private fun fingerprint(words: Set<String>): Int = words.sorted().joinToString(" ").hashCode()

    /** Remembers a page, dropping the oldest so a long session cannot grow without limit. */
    private fun <T> remember(set: LinkedHashSet<T>, value: T) {
        set.add(value)
        while (set.size > MAX_REMEMBERED_PAGES) {
            val oldest = set.iterator()
            if (!oldest.hasNext()) return
            oldest.next()
            oldest.remove()
        }
    }

    companion object {
        /** Word sets this far apart are different pages. */
        const val PAGE_DISTANCE = 0.5

        /** Pages remembered per session as already counted. */
        const val MAX_REMEMBERED_PAGES = 120

        /** Jaccard distance: 0 for identical word sets, 1 for disjoint ones. */
        fun distance(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() && b.isEmpty()) return 0.0
            val union = a.size + b.size - a.intersect(b).size
            if (union == 0) return 0.0
            return 1.0 - a.intersect(b).size.toDouble() / union
        }
    }
}

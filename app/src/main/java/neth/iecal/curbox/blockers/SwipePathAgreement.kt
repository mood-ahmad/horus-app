package neth.iecal.curbox.blockers

/**
 * One page can reach the counter twice. The pager we know by view id counts a swipe, and the app's
 * own script counts the same page a moment later from the text it read. Both are right about the
 * page, and only one of them may count it.
 *
 * The swipe path counts a run, not a page, so it leaves behind the text of the page it counted.
 * The script path asks here whether the page it is about to count is that same page.
 */
object SwipePathAgreement {

    /**
     * How long after a swipe count the same page may still arrive from the script path. The pager
     * settle re-read lands within a few hundred milliseconds, so this is generous.
     */
    const val WINDOW_MS = 3000L

    /** A short page is compared whole; a long one only where it is long enough to be distinctive. */
    private const val MIN_PREFIX_CHARS = 24

    /**
     * True when both reads describe the same page. The two reads come from the same text, so they
     * are equal after whitespace is folded, or one is the other with a label added or cut off.
     */
    fun samePage(swipeText: String?, pageText: String): Boolean {
        val first = normalize(swipeText)
        val second = normalize(pageText)
        if (first.isEmpty() || second.isEmpty()) return false
        if (first == second) return true
        val shorter = if (first.length <= second.length) first else second
        val longer = if (first.length <= second.length) second else first
        if (shorter.length < MIN_PREFIX_CHARS) return false
        return longer.startsWith(shorter) || first.endsWith(second) || second.endsWith(first)
    }

    /**
     * True when the script path must leave this page to the swipe path, because that path counted
     * this same page within [windowMs].
     */
    fun alreadyCountedBySwipe(
        swipeText: String?,
        swipeAt: Long?,
        pageText: String,
        now: Long,
        windowMs: Long = WINDOW_MS
    ): Boolean {
        if (swipeAt == null) return false
        val age = now - swipeAt
        if (age < 0 || age > windowMs) return false
        return samePage(swipeText, pageText)
    }

    private fun normalize(text: String?): String =
        text.orEmpty().replace(WHITESPACE, " ").trim()

    private val WHITESPACE = Regex("\\s+")
}

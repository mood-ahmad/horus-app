package neth.iecal.curbox.blockers

/**
 * How one reel is told apart from the next.
 *
 * A reel is identified structurally first: the pager position the event carries, or the row the page
 * reports for itself. The text is a tiebreaker, for a page with no index and for an app that reuses
 * one row number for every page.
 *
 * Two consecutive reels by the same account, with no caption and no visible counts, produce the same
 * text. Text alone therefore cannot count them, and counting nothing is what made a reel limit look
 * broken. When there is no index either, [compareReelIdentity] says so instead of quietly treating
 * the second page as the first one read again.
 */
data class ReelIdentity(
    /** Pager position or the page's own row. Null when this detector could not read one. */
    val index: Int?,
    val author: String,
    val text: String
)

enum class ReelChange {
    /** A reel this session has not seen: it counts. */
    NEW,

    /** The same reel, read again: it does not count. */
    SAME,

    /** No index and no textual difference: the detector cannot tell these two pages apart. */
    AMBIGUOUS
}

/** The decision, and what decided it: "index", "text", "first" or "none". */
data class ReelVerdict(val change: ReelChange, val decidedBy: String)

fun compareReelIdentity(
    previous: ReelIdentity?,
    current: ReelIdentity,
    substantialTextChange: (String, String) -> Boolean
): ReelVerdict {
    if (previous == null) return ReelVerdict(ReelChange.NEW, "first")

    val previousIndex = previous.index
    val currentIndex = current.index

    // A different position inside one session is a different reel, whatever the text says.
    if (previousIndex != null && currentIndex != null && previousIndex != currentIndex) {
        return ReelVerdict(ReelChange.NEW, "index")
    }

    if (previous.text == current.text) {
        // Both positions known and equal: the same page read twice.
        return if (previousIndex != null && currentIndex != null) {
            ReelVerdict(ReelChange.SAME, "index")
        } else {
            ReelVerdict(ReelChange.AMBIGUOUS, "none")
        }
    }

    if (previous.text.isEmpty() || current.text.isEmpty()) return ReelVerdict(ReelChange.NEW, "text")

    return if (substantialTextChange(current.text, previous.text)) {
        ReelVerdict(ReelChange.NEW, "text")
    } else {
        ReelVerdict(ReelChange.SAME, "text")
    }
}

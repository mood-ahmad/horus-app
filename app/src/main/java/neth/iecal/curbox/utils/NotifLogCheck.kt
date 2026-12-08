package neth.iecal.curbox.utils

/**
 * Reads the notification log and answers one question: did a notification get taken out of the
 * shade and put straight back?
 *
 * Why it exists: a countdown notification flickered in the shade on Mohamad's phone while he was
 * scrolling. The log showed a cancel of id=1001 followed a couple of milliseconds later by a post
 * of id=1001, several times a second. That pair is the flicker, and it is visible in the log alone,
 * so it can be checked without watching the phone: [flickerPairs] lists every cancel that a post of
 * the same id followed within a second, and [postBursts] lists every id posted more than once
 * inside a second.
 *
 * Nothing here reads Android: it parses the lines [NotifLog] writes, so a unit test can hold it to
 * the exact shapes the log produces.
 */
object NotifLogCheck {

    /** How close a post has to follow a cancel for the pair to count as a flicker. */
    const val WINDOW_MS: Long = 1_000L

    /**
     * How close two posts of the same id have to be to count as a burst. A countdown that only
     * posts when the visible second moves posts a second or more apart, so anything closer than
     * this is the same notification being rebuilt.
     */
    const val BURST_MS: Long = 900L

    private const val DAY_MS = 24L * 60L * 60L * 1_000L

    private data class Entry(
        val line: String,
        val atMillis: Long,
        val action: String,
        val id: Int
    )

    /**
     * Every cancel that a post of the same id followed within [windowMs]. Empty means nothing was
     * taken out of the shade and put straight back.
     */
    fun flickerPairs(lines: List<String>, windowMs: Long = WINDOW_MS): List<String> {
        val entries = parse(lines)
        val pairs = mutableListOf<String>()
        for (i in entries.indices) {
            val cancel = entries[i]
            if (cancel.action != "cancel") continue
            val next = entries.drop(i + 1).firstOrNull { it.id == cancel.id } ?: continue
            if (next.action != "post") continue
            if (next.atMillis - cancel.atMillis <= windowMs) pairs.add(cancel.line)
        }
        return pairs
    }

    /**
     * Every id that was posted more than once inside [windowMs], newest run first. A countdown that
     * only changes its text once a second posts once; a burst means the same notification was
     * rebuilt again and again.
     */
    fun postBursts(lines: List<String>, windowMs: Long = BURST_MS): List<String> {
        val posts = parse(lines).filter { it.action == "post" }
        val bursts = mutableListOf<String>()
        var i = 0
        while (i < posts.size) {
            val first = posts[i]
            var j = i + 1
            while (j < posts.size &&
                posts[j].id == first.id &&
                posts[j].atMillis - first.atMillis < windowMs
            ) {
                j++
            }
            if (j - i > 1) bursts.add(posts[i].line)
            i = j
        }
        return bursts
    }

    /**
     * The log lines, oldest first, with each line's time of day turned into a millisecond offset.
     * [NotifLog.lines] hands them over newest first and the stamp carries no date, so the order is
     * detected here and a clock that goes backwards is read as the next day.
     */
    private fun parse(lines: List<String>): List<Entry> {
        val parsed = lines.mapNotNull { line ->
            val m = LINE.matchEntire(line) ?: return@mapNotNull null
            val hours = m.groupValues[1].toLong()
            val minutes = m.groupValues[2].toLong()
            val seconds = m.groupValues[3].toLong()
            val millis = m.groupValues[4].toLong()
            Entry(
                line = line,
                atMillis = ((hours * 60 + minutes) * 60 + seconds) * 1_000 + millis,
                action = m.groupValues[5],
                id = m.groupValues[6].toInt()
            )
        }
        if (parsed.size < 2) return parsed
        val ordered = if (parsed.first().atMillis > parsed.last().atMillis) parsed.reversed() else parsed
        var dayOffset = 0L
        var previous = Long.MIN_VALUE
        return ordered.map { entry ->
            var at = entry.atMillis + dayOffset
            if (at < previous) {
                dayOffset += DAY_MS
                at = entry.atMillis + dayOffset
            }
            previous = at
            entry.copy(atMillis = at)
        }
    }

    private val LINE = Regex(
        "^\\s*(\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})\\s+(\\S+)\\s+id=(-?\\d+)\\b.*$"
    )
}

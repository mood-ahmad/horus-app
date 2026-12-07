package neth.iecal.curbox.utils

import neth.iecal.curbox.data.db.FocusStatsEntity

object FocusGoalProgress {
    /** The time between [from] and [to] spent focusing, with overlapping sessions merged. */
    fun focusRanges(
        sessions: List<FocusStatsEntity>,
        from: Long,
        to: Long,
        now: Long
    ): List<Pair<Long, Long>> {
        val ranges = sessions.mapNotNull { session ->
            val clippedStart = maxOf(session.startTimeInMillis, from)
            val clippedEnd = minOf(effectiveEnd(session, now), to)
            if (clippedEnd > clippedStart) clippedStart to clippedEnd else null
        }.sortedBy { it.first }

        val merged = mutableListOf<Pair<Long, Long>>()
        for (range in ranges) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, range.second)
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    /** When a session ended: now for one still running, its own end otherwise. */
    fun effectiveEnd(session: FocusStatsEntity, now: Long): Long =
        if (session.status == RUNNING_STATUS) {
            minOf(now, session.estimatedEndTimeInMillis)
        } else {
            session.actualEndTimeInMillis
        }

    fun durationWithinDay(
        sessions: List<FocusStatsEntity>,
        dayStart: Long,
        dayEnd: Long,
        now: Long
    ): Long {
        val ranges = sessions.mapNotNull { session ->
            val sessionEnd = if (session.status == RUNNING_STATUS) {
                minOf(now, session.estimatedEndTimeInMillis)
            } else {
                session.actualEndTimeInMillis
            }
            val clippedStart = maxOf(session.startTimeInMillis, dayStart)
            val clippedEnd = minOf(sessionEnd, dayEnd)
            if (clippedEnd > clippedStart) clippedStart to clippedEnd else null
        }.sortedBy { it.first }

        var total = 0L
        var currentStart = 0L
        var currentEnd = 0L
        ranges.forEachIndexed { index, range ->
            if (index == 0) {
                currentStart = range.first
                currentEnd = range.second
            } else if (range.first <= currentEnd) {
                currentEnd = maxOf(currentEnd, range.second)
            } else {
                total += currentEnd - currentStart
                currentStart = range.first
                currentEnd = range.second
            }
        }
        if (ranges.isNotEmpty()) {
            total += currentEnd - currentStart
        }
        return total
    }

    private const val RUNNING_STATUS = 0
}

package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.ReelTimeConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why the reel blocker is or is not acting, in one line, for the device report.
 *
 * The report used to print "active=false" and nothing else, and that word cannot be read: it covers a
 * master switch he turned off, a temporary disable, and a schedule whose hours the clock is outside.
 * None of those is a detection problem, and each is fixed in a different place, so the report has to
 * say which one it is instead of leaving him to guess.
 */
fun describeReelGate(
    isActive: Boolean,
    temporarilyDisabledUntilMs: Long,
    nowMs: Long,
    scheduleLabel: String,
    windowStartMs: Long?,
    windowEndMs: Long?,
    countLimit: Int,
    usageLimitMinutes: Long
): String {
    val clock = SimpleDateFormat("HH:mm", Locale.US)
    fun at(ms: Long) = clock.format(Date(ms))

    if (!isActive) {
        return "master switch is off, so nothing is blocked and no hour is consulted"
    }
    if (temporarilyDisabledUntilMs > nowMs) {
        return "on, but temporarily disabled until " + at(temporarilyDisabledUntilMs)
    }
    if (windowStartMs == null || windowEndMs == null) {
        return "on, but the clock is outside its active hours (now " + at(nowMs) +
            "; stored hours: " + scheduleLabel + "), so reels are free right now"
    }
    val limits = when {
        countLimit > 0 && usageLimitMinutes > 0 ->
            "a limit of " + countLimit + " reels and " + usageLimitMinutes + " minutes a day"
        countLimit > 0 -> "a limit of " + countLimit + " reels a day"
        usageLimitMinutes > 0 -> "a limit of " + usageLimitMinutes + " minutes a day"
        else -> "no count or usage limit, so a reel is blocked as soon as it opens"
    }
    return "on and inside its active hours (" + at(windowStartMs) + " to " + at(windowEndMs) +
        ", now " + at(nowMs) + "), with " + limits
}

/** The stored hours in words, so the gate line can say what it compared the clock against. */
fun describeSchedule(schedule: ReelTimeConfig?): String {
    if (schedule == null) return "no schedule is stored"
    fun hhmm(hour: Int, minute: Int) = String.format(Locale.US, "%02d:%02d", hour, minute)
    if (!schedule.isEveryday) return "different hours on each day"
    val intervals = schedule.everydayIntervals
    if (intervals.isEmpty()) return "every day, with no hour interval stored"
    return "every day " + intervals.joinToString(", ") {
        hhmm(it.startHour, it.startMinute) + "-" + hhmm(it.endHour, it.endMinute)
    }
}

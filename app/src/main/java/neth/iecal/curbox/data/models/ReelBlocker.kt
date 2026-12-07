package neth.iecal.curbox.data.models

import com.google.gson.Gson
import neth.iecal.curbox.hardcoded.ReelAppConfig

data class ReelBlocker(
    val warningScreenConfig: AppBlockerWarningScreenConfig = AppBlockerWarningScreenConfig(),
    val config: ReelBlockerConfig? = null,
    @Deprecated("Use config")
    val blockingType: ReelBlockingType = ReelBlockingType.TIMED,
    @Deprecated("Use config")
    val settings: String = "",
    val isActive: Boolean = false,
    val temporarilyDisabledUntilMs: Long = 0L,
    @Deprecated("Superseded by blockedPackages. Kept only so a config stored by an older build can be migrated once.")
    val excludedPackages: List<String> = emptyList(),
    val allowInstagramReelsFromDmInbox: Boolean = false,
    /**
     * The supported apps the blocker acts on. A package in this list is blocked when a short video
     * opens; a package that is not listed is left alone.
     *
     * Null means the config was stored by a build that had no such field, so
     * [effectiveBlockedPackages] has to read the old exemption list instead. Nothing keeps it null.
     */
    val blockedPackages: List<String>? = null,
    /**
     * True when [config]'s schedule holds the hours the blocker is on.
     *
     * That is what this build means by the schedule, and what upstream changed the meaning to: reels
     * are free outside those hours, and inside them they are blocked once a limit is used up, or at
     * once when no limit is set. A config stored before this field existed holds the opposite, the
     * hours reels were allowed, so [upgradeLegacyConfig] converts it once and writes it back.
     */
    val scheduleIsActiveHours: Boolean = false
)

data class ReelBlockerConfig(
    val schedule: ReelTimeConfig = ReelTimeConfig(),
    val usage: ReelUsageConfig = ReelUsageConfig(),
    val reelCount: ReelCountConfig = ReelCountConfig()
)

@Suppress("DEPRECATION")
fun ReelBlocker.upgradeLegacyConfig(gson: Gson = Gson()): ReelBlocker {
    if (config != null && scheduleIsActiveHours) return this

    val allowedHoursConfig = when (blockingType) {
        ReelBlockingType.TIMED -> ReelBlockerConfig(
            schedule = gson.fromJsonOrNull<ReelTimeConfig>(settings) ?: ReelTimeConfig()
        )
        ReelBlockingType.USAGE -> ReelBlockerConfig(
            schedule = ReelTimeConfig.allDay(),
            usage = gson.fromJsonOrNull<ReelUsageConfig>(settings) ?: ReelUsageConfig()
        )
        ReelBlockingType.REEL_COUNT -> ReelBlockerConfig(
            schedule = ReelTimeConfig.allDay(),
            reelCount = gson.fromJsonOrNull<ReelCountConfig>(settings) ?: ReelCountConfig()
        )
    }
    return copy(
        config = allowedHoursConfig.toActiveHoursConfig(),
        settings = "",
        scheduleIsActiveHours = true
    )
}

/**
 * The same config with its schedule read as active hours.
 *
 * Old rule: reels were blocked outside the allowed hours, and the limits applied inside them.
 * New rule: reels are free outside the active hours, and inside them they are blocked once a limit
 * is used up, or right away when no limit is set. Without limits the old meaning is exactly the
 * opposite hours. With limits there is no exact match, so the limits are kept and apply all day.
 */
private fun ReelBlockerConfig.toActiveHoursConfig(): ReelBlockerConfig {
    val hasLimit = (0..6).any { day -> usage.limitFor(day) > 0 || reelCount.limitFor(day) > 0 }
    return copy(schedule = if (hasLimit) ReelTimeConfig.allDay() else schedule.opposite())
}

private fun ReelTimeConfig.opposite(): ReelTimeConfig {
    if (isEveryday) {
        return ReelTimeConfig(isEveryday = true, everydayIntervals = oppositeOf(everydayIntervals))
    }
    val opposite = mutableMapOf<Int, MutableList<TimeInterval>>()
    for (day in 0..6) opposite[day] = oppositeOf(dailyIntervals[day].orEmpty())
    return ReelTimeConfig(isEveryday = false, dailyIntervals = opposite)
}

/**
 * Every minute the intervals leave out, as intervals.
 *
 * The old check read only the current day's list, so an overnight interval covered both ends of that
 * same day; this reads the minutes the same way, so the two meanings line up.
 */
private fun oppositeOf(intervals: List<TimeInterval>): MutableList<TimeInterval> {
    val covered = BooleanArray(1440)
    intervals.forEach { interval ->
        val start = (interval.startHour * 60 + interval.startMinute).coerceIn(0, 1440)
        val end = (interval.endHour * 60 + interval.endMinute).coerceIn(0, 1440)
        if (start <= end) {
            for (minute in start until end) covered[minute] = true
        } else {
            for (minute in start until 1440) covered[minute] = true
            for (minute in 0 until end) covered[minute] = true
        }
    }
    val result = mutableListOf<TimeInterval>()
    var minute = 0
    while (minute < 1440) {
        if (covered[minute]) {
            minute++
            continue
        }
        val start = minute
        while (minute < 1440 && !covered[minute]) minute++
        result += TimeInterval(start / 60, start % 60, minute / 60, minute % 60)
    }
    return result
}

enum class ReelBlockingType{
    TIMED, USAGE, REEL_COUNT
}

data class ReelTimeConfig(
    var isEveryday: Boolean = true,
    // All day by default: the schedule sheet opens on "All day" until the user picks Daily or Custom.
    var everydayIntervals: MutableList<TimeInterval> = mutableListOf(TimeInterval(0, 0, 24, 0)),
    var dailyIntervals: MutableMap<Int, MutableList<TimeInterval>> = mutableMapOf()
) {
    companion object {
        fun allDay() = ReelTimeConfig(
            everydayIntervals = mutableListOf(TimeInterval(0, 0, 24, 0))
        )
    }
}


data class ReelUsageConfig(
    var isDailyUniform: Boolean = true,
    // 24 hours 00 minutes by default, applied to every day.
    var uniformLimit: Long = 24 * 60,
    val dailyLimits: LongArray = LongArray(7) { 0 } // 0=Sunday
) {
    /** Minutes allowed on [day] (0=Sunday). Zero means no limit is set. */
    fun limitFor(day: Int): Long = if (isDailyUniform) uniformLimit else dailyLimits[day]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ReelUsageConfig

        if (isDailyUniform != other.isDailyUniform) return false
        if (uniformLimit != other.uniformLimit) return false
        if (!dailyLimits.contentEquals(other.dailyLimits)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = isDailyUniform.hashCode()
        result = 31 * result + uniformLimit.hashCode()
        result = 31 * result + dailyLimits.contentHashCode()
        return result
    }
}

data class ReelCountConfig(
    var isDailyUniform: Boolean = true,
    // 3 reels by default, applied to every day.
    var uniformLimit: Int = 3,
    val dailyLimits: IntArray = IntArray(7) { 0 } // 0=Sunday
) {
    /** Reels allowed on [day] (0=Sunday). Zero means no limit is set. */
    fun limitFor(day: Int): Int = if (isDailyUniform) uniformLimit else dailyLimits[day]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ReelCountConfig

        if (isDailyUniform != other.isDailyUniform) return false
        if (uniformLimit != other.uniformLimit) return false
        if (!dailyLimits.contentEquals(other.dailyLimits)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = isDailyUniform.hashCode()
        result = 31 * result + uniformLimit.hashCode()
        result = 31 * result + dailyLimits.contentHashCode()
        return result
    }
}

/** Every package of a supported short-video app that is installed on this device. */
fun installedSupportedPackages(installed: Set<String>): Set<String> =
    ReelAppConfig.reelData.keys.filterTo(LinkedHashSet()) { it in installed }

/**
 * What a config stored before [ReelBlocker.blockedPackages] existed means on this device.
 *
 * The old list held the apps to leave alone, and an empty list meant "block every supported app".
 * Both readings become an explicit blocked list, so an existing install keeps behaving exactly as
 * it did before the field was introduced.
 */
fun ReelBlocker.legacyBlockedPackages(installed: Set<String>): Set<String> {
    val supported = installedSupportedPackages(installed)
    if (excludedPackages.isEmpty()) return supported
    return supported - excludedPackages.toSet()
}

/**
 * The blocked set this config means right now. A config stored by an older build is read through
 * the migration until it has been written back, so an install that was blocking every app keeps
 * blocking every app.
 */
fun ReelBlocker.effectiveBlockedPackages(installed: Set<String>): Set<String> {
    val stored = blockedPackages ?: return legacyBlockedPackages(installed)
    // A list saved by a build that still had a detector for an app this one no longer has must not
    // keep the app in the blocker: nothing would ever detect it there, and the selection would
    // disagree with the detectors.
    return stored.filterTo(LinkedHashSet()) { it in ReelAppConfig.reelData.keys }
}

/**
 * This config with the migration written in, or null when there is nothing to migrate.
 *
 * A fresh install lands on the same list without migrating: its exclusion list is empty, which reads
 * as every supported installed app, and that is exactly the default the new model wants. What makes
 * the feature opt-in is the master switch, not an empty list.
 */
fun ReelBlocker.migratedBlockedPackages(installed: Set<String>): ReelBlocker? {
    if (blockedPackages != null) return null
    return copy(
        blockedPackages = legacyBlockedPackages(installed).sorted(),
        excludedPackages = emptyList()
    )
}

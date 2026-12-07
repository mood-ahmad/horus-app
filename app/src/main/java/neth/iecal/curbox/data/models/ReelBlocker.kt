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
    val blockedPackages: List<String>? = null
)

data class ReelBlockerConfig(
    val schedule: ReelTimeConfig = ReelTimeConfig(),
    val usage: ReelUsageConfig = ReelUsageConfig(),
    val reelCount: ReelCountConfig = ReelCountConfig()
)

@Suppress("DEPRECATION")
fun ReelBlocker.upgradeLegacyConfig(gson: Gson = Gson()): ReelBlocker {
    if (config != null) return this

    val legacyConfig = when (blockingType) {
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
    return copy(config = legacyConfig, settings = "")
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
fun ReelBlocker.effectiveBlockedPackages(installed: Set<String>): Set<String> =
    blockedPackages?.toSet() ?: legacyBlockedPackages(installed)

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

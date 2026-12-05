package neth.iecal.curbox.anti_stimulants

import neth.iecal.curbox.data.models.AppGroup

data class MindfulMessageVariableValues(
    val appName: String,
    val appUsageTodayMs: Long = 0L,
    val appUsageYesterdayMs: Long = 0L,
    val appOpensToday: Int = 0,
    val screenTimeTodayMs: Long = 0L,
    val screenTimeYesterdayMs: Long = 0L,
    val liveSessionMs: Long = 0L,
    val reelCount: Int = 0,
    val todayUsageByPackage: Map<String, Long> = emptyMap(),
    val yesterdayUsageByPackage: Map<String, Long> = emptyMap()
)

/**
 * Localised unit templates for the usage and session variables. Each one takes positional integers
 * (`%1$d`, and `%2$d` for the session minutes and seconds form). The defaults are the English ones so
 * callers that do not pass units, such as unit tests, keep the old output.
 */
data class MindfulMessageUnits(
    val hours: String = "%1\$d hr",
    val minutes: String = "%1\$d mins",
    val sessionMinSec: String = "%1\$dm %2\$ds",
    val sessionSec: String = "%1\$ds",
    val zeroUsage: String = "0 mins"
) {
    companion object {
        fun from(context: android.content.Context): MindfulMessageUnits {
            val r = context.resources
            return MindfulMessageUnits(
                hours = r.getString(neth.iecal.curbox.R.string.mindful_unit_hours),
                minutes = r.getString(neth.iecal.curbox.R.string.mindful_unit_minutes),
                sessionMinSec = r.getString(neth.iecal.curbox.R.string.mindful_session_min_sec),
                sessionSec = r.getString(neth.iecal.curbox.R.string.mindful_session_sec),
                zeroUsage = r.getString(neth.iecal.curbox.R.string.mindful_usage_zero)
            )
        }
    }
}

object MindfulMessageVariables {
    private val groupUsageTodayPattern = Regex("\\{group_usage_today:([^{}]+)\\}")
    private val groupUsageYesterdayPattern = Regex("\\{group_usage_yesterday:([^{}]+)\\}")

    fun format(
        template: String,
        values: MindfulMessageVariableValues,
        mindfulApps: Collection<String>,
        appGroups: List<AppGroup>,
        units: MindfulMessageUnits = MindfulMessageUnits()
    ): String {
        val mindfulPackages = mindfulApps.toSet()
        val mindfulAppsUsageToday = values.todayUsageByPackage
            .filterKeys { it in mindfulPackages }
            .values
            .sum()

        return template
            .replace("{app_name}", values.appName)
            .replace("{app_usage_today}", formatUsage(values.appUsageTodayMs, units))
            .replace("{app_usage_yesterday}", formatUsage(values.appUsageYesterdayMs, units))
            .replace("{app_opens_today}", values.appOpensToday.toString())
            .replace("{screentime_today}", formatUsage(values.screenTimeTodayMs, units))
            .replace("{screentime_yesterday}", formatUsage(values.screenTimeYesterdayMs, units))
            .replace("{mindful_apps_usage_today}", formatUsage(mindfulAppsUsageToday, units))
            .replace("{live_session_duration}", formatSession(values.liveSessionMs, units))
            .replace("{reel_count}", values.reelCount.toString())
            .replaceGroupUsage(groupUsageTodayPattern, values.todayUsageByPackage, appGroups, units)
            .replaceGroupUsage(
                groupUsageYesterdayPattern,
                values.yesterdayUsageByPackage,
                appGroups,
                units
            )
    }

    fun needsTodayUsage(template: String): Boolean = listOf(
        "{app_usage_today}",
        "{app_opens_today}",
        "{screentime_today}",
        "{mindful_apps_usage_today}"
    ).any(template::contains) || groupUsageTodayPattern.containsMatchIn(template)

    fun needsYesterdayUsage(template: String): Boolean = listOf(
        "{app_usage_yesterday}",
        "{screentime_yesterday}"
    ).any(template::contains) || groupUsageYesterdayPattern.containsMatchIn(template)

    fun needsReelCount(template: String): Boolean = template.contains("{reel_count}")

    private fun String.replaceGroupUsage(
        pattern: Regex,
        usageByPackage: Map<String, Long>,
        appGroups: List<AppGroup>,
        units: MindfulMessageUnits
    ): String = pattern.replace(this) { match ->
        val requestedName = match.groupValues[1].trim()
        val matchingGroups = appGroups.filter { it.name.trim().equals(requestedName, ignoreCase = true) }
        if (matchingGroups.isEmpty()) {
            match.value
        } else {
            val packages = matchingGroups.flatMap { it.selectedPackages }.toSet()
            formatUsage(packages.sumOf { usageByPackage[it] ?: 0L }, units)
        }
    }

    private fun formatUsage(durationMs: Long, units: MindfulMessageUnits): String {
        val safe = durationMs.coerceAtLeast(0L)
        val hours = (safe / (1000 * 60 * 60)).toInt()
        val minutes = ((safe % (1000 * 60 * 60)) / (1000 * 60)).toInt()
        val parts = ArrayList<String>()
        if (hours > 0) parts.add(String.format(java.util.Locale.ROOT, units.hours, hours))
        if (minutes > 0) parts.add(String.format(java.util.Locale.ROOT, units.minutes, minutes))
        return if (parts.isEmpty()) units.zeroUsage else parts.joinToString(" ")
    }

    private fun formatSession(durationMs: Long, units: MindfulMessageUnits): String {
        val totalSeconds = durationMs.coerceAtLeast(0L) / 1000
        val minutes = (totalSeconds / 60).toInt()
        val seconds = (totalSeconds % 60).toInt()
        return if (minutes > 0) {
            String.format(java.util.Locale.ROOT, units.sessionMinSec, minutes, seconds)
        } else {
            String.format(java.util.Locale.ROOT, units.sessionSec, seconds)
        }
    }
}

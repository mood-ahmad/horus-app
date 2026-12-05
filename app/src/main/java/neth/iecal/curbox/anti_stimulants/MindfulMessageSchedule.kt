package neth.iecal.curbox.anti_stimulants

import kotlin.math.pow
import kotlin.random.Random

/**
 * Timing of the mindful message.
 *
 * The first message after opening a supported app is exactly [OPEN_DELAY_MS] later, with no jitter,
 * whatever the person is doing in the app. Every later gap in that visit is drawn fresh from a band
 * that narrows as the day goes on: gap number n is drawn uniformly from
 *   [max(FLOOR_LOW, 5 min * 0.72^n), max(FLOOR_HIGH, 10 min * 0.72^n)]
 * so the band converges to 45 to 90 seconds after about six appearances. The overlay then stays up
 * for a random 8 to 14 seconds.
 */
object MindfulMessageSchedule {
    /** First message of a visit, measured from the app coming to the foreground. */
    const val OPEN_DELAY_MS = 5 * 60_000L
    const val FIRST_LOW_MS = 5 * 60_000L
    const val FIRST_HIGH_MS = 10 * 60_000L
    const val FLOOR_LOW_MS = 45_000L
    const val FLOOR_HIGH_MS = 90_000L
    const val DECAY = 0.72
    const val DISPLAY_LOW_MS = 8_000L
    const val DISPLAY_HIGH_MS = 14_000L

    fun gapBand(appearanceCount: Int): Pair<Long, Long> {
        val factor = DECAY.pow(appearanceCount.coerceAtLeast(0).toDouble())
        val low = maxOf(FLOOR_LOW_MS, (FIRST_LOW_MS * factor).toLong())
        val high = maxOf(FLOOR_HIGH_MS, (FIRST_HIGH_MS * factor).toLong())
        return low to maxOf(low, high)
    }

    fun nextGapMs(appearanceCount: Int, random: Random = Random.Default): Long {
        val (low, high) = gapBand(appearanceCount)
        return if (high <= low) low else random.nextLong(low, high + 1)
    }

    fun displayMs(random: Random = Random.Default): Long =
        random.nextLong(DISPLAY_LOW_MS, DISPLAY_HIGH_MS + 1)
}

/** Appearances so far today, kept on the device. A new calendar day starts again at the 5 to 10 minute band. */
class MindfulMessageDayCounter(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mindful_schedule", android.content.Context.MODE_PRIVATE)

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())

    fun count(): Int = if (prefs.getString("day", null) == today()) prefs.getInt("count", 0) else 0

    fun increment() {
        prefs.edit().putString("day", today()).putInt("count", count() + 1).apply()
    }
}

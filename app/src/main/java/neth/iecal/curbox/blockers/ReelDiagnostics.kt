package neth.iecal.curbox.blockers

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last few hundred detection decisions, kept in memory only.
 *
 * A counter that does not move is impossible to diagnose from the outside: the decision is made from
 * window geometry, pager text and paging behaviour, none of which is visible to the person using the
 * app. This keeps the decision for each event, with the reason, so the in-app report can show exactly
 * why a page was counted or skipped. Nothing here is written to disk and nothing leaves the device.
 */
object ReelDiagnostics {

    data class Entry(
        val atMs: Long,
        val packageName: String,
        val eventType: String,
        val fullScreen: Boolean,
        val pagerFound: Boolean,
        val wordCount: Int,
        val streak: Int,
        val token: String?,
        val counted: Boolean,
        val amount: Int,
        val reason: String
    )

    const val CAPACITY = 200

    private val entries = ArrayDeque<Entry>(CAPACITY)

    @Synchronized
    fun record(
        packageName: String,
        eventType: String,
        fullScreen: Boolean,
        pagerFound: Boolean,
        wordCount: Int,
        streak: Int,
        token: String?,
        counted: Boolean,
        amount: Int,
        reason: String
    ) {
        if (entries.size >= CAPACITY) entries.removeFirst()
        entries.addLast(
            Entry(
                atMs = System.currentTimeMillis(),
                packageName = packageName,
                eventType = eventType,
                fullScreen = fullScreen,
                pagerFound = pagerFound,
                wordCount = wordCount,
                streak = streak,
                token = token,
                counted = counted,
                amount = amount,
                reason = reason
            )
        )
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun clear() = entries.clear()

    /** Oldest first, one decision per line. */
    fun format(entries: List<Entry>): String {
        if (entries.isEmpty()) return "No decisions recorded yet."
        val time = SimpleDateFormat("HH:mm:ss", Locale.US)
        return entries.joinToString("\n") { entry ->
            val decision = if (entry.counted) "counted +${entry.amount}" else "skipped"
            buildString {
                append(time.format(Date(entry.atMs))).append("  ")
                append(entry.packageName).append("  ")
                append(entry.eventType).append("  ")
                append("full=").append(entry.fullScreen).append("  ")
                append("pager=").append(entry.pagerFound).append("  ")
                append("words=").append(entry.wordCount).append("  ")
                append("streak=").append(entry.streak).append("  ")
                append("token=").append(entry.token ?: "-").append("  ")
                append(decision).append("  ")
                append('(').append(entry.reason).append(')')
            }
        }
    }
}

package neth.iecal.curbox.blockers

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why the counter did or did not move.
 *
 * The accessibility service runs in its own process (`:app_blocker_service` in the manifest), so an
 * in-memory buffer would always read as empty from the settings screen. Every decision therefore goes
 * to a rolling log file, and the counter's current state to a status file, both in the app's files
 * directory, which both processes share.
 *
 * Each line names the signal that decided it - a script token, an index move, geometry with a word
 * change, or nothing - plus the values behind the decision, so a device can be diagnosed without
 * guessing. Nothing leaves the device unless the person copies it out.
 */
object ReelDiagnostics {

    const val LOG_FILE = "reel_diagnostics.log"
    const val STATUS_FILE = "reel_diagnostics_status.txt"

    /** Newest lines kept in the log file. */
    const val MAX_LOG_LINES = 400

    private const val MAX_LOG_BYTES = 96 * 1024L

    /** The same skip repeated inside this window is one line, not a flood. */
    const val THROTTLE_MS = 2_000L

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastKey: String? = null

    @Volatile
    private var lastAtMs = 0L

    /** One decision about one event. */
    data class Decision(
        val counted: Boolean,
        val amount: Int,
        /** script-index, script-scroll+text, behaviour-index, behaviour-scroll+text, or none. */
        val signal: String,
        val index: Int,
        val words: Int,
        val distance: Double,
        val streak: Int,
        val pageSerial: Int,
        val fullScreen: Boolean,
        val pagerFound: Boolean,
        /** Signed vertical scroll the event reported, 0 when the app did not say. */
        val scrollDeltaY: Int,
        val reason: String
    )

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun record(
        packageName: String,
        eventType: String,
        decision: Decision,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val context = appContext ?: return
        val key = packageName + "|" + decision.counted + "|" + decision.reason
        if (!decision.counted && key == lastKey && nowMs - lastAtMs < THROTTLE_MS) return
        lastKey = key
        lastAtMs = nowMs
        appendLine(File(context.filesDir, LOG_FILE), formatLine(nowMs, packageName, eventType, decision))
    }

    fun writeStatus(status: Map<String, String>) {
        val context = appContext ?: return
        val text = status.entries.joinToString("\n") { entry ->
            entry.key + "=" + entry.value.replace('\n', ' ')
        } + "\n"
        try {
            File(context.filesDir, STATUS_FILE).writeText(text)
        } catch (_: Throwable) {
        }
    }

    fun readStatus(context: Context): Map<String, String> =
        parseStatus(readText(File(context.filesDir, STATUS_FILE)))

    fun readLog(context: Context): String =
        readText(File(context.filesDir, LOG_FILE))

    fun clear(context: Context) {
        try {
            File(context.filesDir, LOG_FILE).delete()
        } catch (_: Throwable) {
        }
        lastKey = null
        lastAtMs = 0L
    }

    fun formatLine(
        atMs: Long,
        packageName: String,
        eventType: String,
        decision: Decision
    ): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(atMs))
        val head = if (decision.counted) "counted +" + decision.amount else "skip"
        val distance = String.format(Locale.US, "%.2f", decision.distance)
        return buildString {
            append(time).append("  ")
            append(packageName).append("  ")
            append(eventType).append("  ")
            append(head)
            append("  signal=").append(decision.signal)
            append(" index=").append(decision.index)
            append(" words=").append(decision.words)
            append(" distance=").append(distance)
            append(" streak=").append(decision.streak)
            append(" serial=").append(decision.pageSerial)
            append(" full=").append(decision.fullScreen)
            append(" pager=").append(decision.pagerFound)
            append(" dy=").append(decision.scrollDeltaY)
            append("  ").append(decision.reason)
        }
    }

    /** Parses the `key=value` status file. Lines without a key are ignored. */
    fun parseStatus(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val at = line.indexOf('=')
            if (at <= 0) continue
            result[line.substring(0, at).trim()] = line.substring(at + 1).trim()
        }
        return result
    }

    /** Keeps only the newest [MAX_LOG_LINES] lines. */
    fun trim(lines: List<String>): List<String> =
        if (lines.size <= MAX_LOG_LINES) lines else lines.takeLast(MAX_LOG_LINES)

    private fun appendLine(file: File, line: String) {
        try {
            file.appendText(line + "\n")
            if (file.length() > MAX_LOG_BYTES) {
                file.writeText(trim(file.readLines()).joinToString("\n") + "\n")
            }
        } catch (_: Throwable) {
        }
    }

    private fun readText(file: File): String =
        try {
            if (file.exists()) file.readText() else ""
        } catch (_: Throwable) {
            ""
        }
}

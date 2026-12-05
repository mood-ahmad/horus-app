package neth.iecal.curbox.anti_stimulants

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why the mindful message did or did not appear.
 *
 * The accessibility service runs in its own process (`:app_blocker_service` in the manifest), so an
 * in-memory buffer here would always read as empty from the settings screen. Everything therefore
 * goes to two files in the app's files directory, which both processes share: a rolling decision log
 * and a one-screen status snapshot the service rewrites whenever its state changes.
 *
 * Nothing leaves the device unless the person copies it out.
 */
object MindfulDiagnostics {

    const val LOG_FILE = "mindful_diagnostics.log"
    const val STATUS_FILE = "mindful_diagnostics_status.txt"

    /** Newest lines kept in the log file. */
    const val MAX_LOG_LINES = 400

    private const val MAX_LOG_BYTES = 96 * 1024L

    /** The same decision repeated inside this window is one line, not a flood. */
    const val THROTTLE_MS = 5_000L

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastKey: String? = null

    @Volatile
    private var lastAtMs: Long = 0L

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /**
     * One decision, timestamped. A repeat of the previous decision, same package and same reason,
     * inside [THROTTLE_MS] is dropped so a busy screen cannot push the interesting lines out.
     */
    fun record(
        packageName: String,
        eventType: String,
        reason: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val context = appContext ?: return
        val key = packageName + "|" + reason
        if (key == lastKey && nowMs - lastAtMs < THROTTLE_MS) return
        lastKey = key
        lastAtMs = nowMs
        appendLine(File(context.filesDir, LOG_FILE), formatLine(nowMs, packageName, eventType, reason))
    }

    /** Rewrites the whole status snapshot. Small and called only when something changes. */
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

    fun formatLine(atMs: Long, packageName: String, eventType: String, reason: String): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(atMs))
        return "$time  $packageName  $eventType  $reason"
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

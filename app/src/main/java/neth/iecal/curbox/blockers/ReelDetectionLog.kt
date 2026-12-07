package neth.iecal.curbox.blockers

import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.hardcoded.ReelAppConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Everything the reel detectors did on this phone, so a dump can say why an app with a reel on
 * screen was neither counted nor blocked.
 *
 * Three things are kept, in memory only: which apps' scripts compiled when the service set up, how
 * many events the accessibility service received from each supported app, and every detection
 * attempt with the reason it returned what it returned. A detector that found nothing and a
 * detector that never ran used to look identical in a report; they no longer do.
 *
 * Nothing here is written to disk and nothing is sent anywhere. It is read back only when the
 * diagnostics screen builds its report.
 */
object ReelDetectionLog {

    /** Attempts kept. Older ones are dropped, and the report says how many were dropped. */
    private const val MAX_ATTEMPTS = 200

    /** How much of a compared text one attempt keeps. A cut text says so in the line. */
    private const val MAX_TEXT = 400
    private const val MAX_EVENT_TEXT = 160

    private val attempts = ArrayDeque<String>()

    private var attemptTotal = 0

    /** package -> "ok" or the parser's complaint, recorded when the scripts are parsed. */
    private val compiled = LinkedHashMap<String, String>()

    /** package -> events received from it since the service started. */
    private val events = LinkedHashMap<String, Int>()
    private var eventTotal = 0
    private var lastEventPackage = ""
    private var lastEventType = ""
    private var lastEventAt = 0L

    /** package -> [text, blank, failed], for the one-line verdict. */
    private val outcomes = LinkedHashMap<String, IntArray>()

    /** The last few raw events from the supported apps, with whether a window root was there. */
    private val recentEvents = ArrayDeque<String>()

    private const val MAX_RECENT_EVENTS = 20

    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** Forgets everything recorded so far, so a report after a fix shows only what happened after it. */
    @Synchronized
    fun clear() {
        attempts.clear()
        attemptTotal = 0
        compiled.clear()
        events.clear()
        recentEvents.clear()
        eventTotal = 0
        lastEventPackage = ""
        lastEventType = ""
        lastEventAt = 0L
        outcomes.clear()
    }

    /**
     * One line per package, recorded when the scripts are parsed. A script that does not compile is
     * the reason its app never answers, and this is where that is written down instead of being
     * lost in a log line nobody reads.
     */
    @Synchronized
    fun recordScript(packageName: String, error: String?) {
        compiled[packageName] = if (error == null) {
            "ok"
        } else {
            "FAIL: " + error.replace("\n", " ")
        }
    }

    /**
     * Every accessibility event from a supported app, counted before any detector runs. This is what
     * separates "the service never heard from this app" from "the service heard from it and the
     * detector found nothing".
     */
    @Synchronized
    fun recordEvent(packageName: String?, eventType: Int, rootAvailable: Boolean? = null) {
        val pkg = packageName ?: return
        if (!ReelAppConfig.reelData.containsKey(pkg)) return
        events[pkg] = (events[pkg] ?: 0) + 1
        eventTotal++
        lastEventPackage = pkg
        lastEventType = typeName(eventType)
        lastEventAt = System.currentTimeMillis()
        recentEvents.addLast(
            clock.format(Date()) + " " + pkg + " " + typeName(eventType) +
                (if (rootAvailable == null) "" else " root=" + (if (rootAvailable) "yes" else "NO"))
        )
        while (recentEvents.size > MAX_RECENT_EVENTS) recentEvents.removeFirst()
    }

    /**
     * One detection attempt: which app, which kind of event, the reason for the result, how long the
     * script took, how many nodes it visited, the position it read and the text it compared.
     */
    @Synchronized
    fun record(
        packageName: String,
        reason: String,
        eventType: Int,
        position: Int?,
        text: String?,
        eventText: String?,
        elapsedMs: Long,
        nodes: Int,
        error: String? = null,
        overOld: Boolean = false
    ) {
        attemptTotal++
        val bucket = when (reason) {
            "text" -> 0
            "blank" -> 1
            else -> 2
        }
        val counts = outcomes.getOrPut(packageName) { IntArray(3) }
        counts[bucket]++

        val line = buildString {
            append(clock.format(Date()))
            append(' ')
            append(packageName)
            append(' ')
            append(typeName(eventType))
            append(" reason=")
            append(reason)
            if (!error.isNullOrBlank()) {
                append(" err=\"")
                append(cut(error, MAX_TEXT))
                append('"')
            }
            append(" took=")
            append(elapsedMs)
            append("ms")
            if (nodes > 0) {
                append(" nodes=")
                append(nodes)
            }
            if (overOld) {
                append(" over-old-budget")
            }
            append(" pos=")
            append(position ?: "none")
            if (!eventText.isNullOrBlank()) {
                append(" event=\"")
                append(cut(eventText, MAX_EVENT_TEXT))
                append('"')
            }
            if (text != null) {
                append(" text=\"")
                append(cut(text, MAX_TEXT))
                append('"')
            }
        }
        attempts.addLast(line)
        while (attempts.size > MAX_ATTEMPTS) attempts.removeFirst()
    }

    /**
     * The whole record: whether each script compiled, what each supported app sent us, and every
     * attempt kept. Every list says how much of it is shown, so a short report is never mistaken for
     * a quiet phone.
     */
    @Synchronized
    fun report(): String = buildString {
        append("scripts: ")
        if (compiled.isEmpty()) {
            append("not parsed yet in this process")
        } else {
            val failed = compiled.count { it.value != "ok" }
            append(compiled.size - failed)
            append(" of ")
            append(compiled.size)
            append(" compiled")
            if (failed > 0) {
                append(", ")
                append(failed)
                append(" FAILED")
            }
        }
        append("\n")
        for ((pkg, state) in compiled) {
            append("  ")
            append(pkg)
            append(": ")
            append(state)
            append("\n")
        }

        append("\nevents from supported apps since the service started: ")
        append(eventTotal)
        if (eventTotal > 0) {
            append(" (last: ")
            append(lastEventPackage)
            append(' ')
            append(lastEventType)
            append(' ')
            append(ago(lastEventAt))
            append(')')
        }
        append("\n")
        if (events.isEmpty()) {
            append("  none: no supported app sent an event, so no detector was asked\n")
        } else {
            for ((pkg, count) in events.entries.sortedByDescending { it.value }) {
                append("  ")
                append(pkg)
                append(' ')
                append(count)
                append('\n')
            }
        }

        append("\nlast events, newest last (showing the last ")
        append(MAX_RECENT_EVENTS)
        append(" of ")
        append(eventTotal)
        append("):\n")
        if (recentEvents.isEmpty()) {
            append("  none\n")
        } else {
            for (line in recentEvents) {
                append("  ")
                append(line)
                append('\n')
            }
        }

        append("\nattempts: ")
        append(attemptTotal)
        if (attemptTotal > MAX_ATTEMPTS) {
            append(", showing the last ")
            append(MAX_ATTEMPTS)
            append(" (")
            append(attemptTotal - MAX_ATTEMPTS)
            append(" older dropped)")
        } else {
            append(", showing all ")
            append(attemptTotal)
        }
        append("\n")
        if (attempts.isEmpty()) {
            append("  none recorded\n")
        } else {
            for (line in attempts) {
                append("  ")
                append(line)
                append('\n')
            }
        }
    }

    /**
     * One line per app that has been asked, counting what its detector answered. Used for the
     * verdict at the top of a report, so a glance says which apps answer and which do not.
     */
    @Synchronized
    fun summary(): String {
        if (attemptTotal == 0) {
            return if (eventTotal == 0) {
                "no reel events since the accessibility service started"
            } else {
                eventTotal.toString() + " events from supported apps, no detection attempt recorded"
            }
        }
        return outcomes.entries.joinToString("; ") { (pkg, counts) ->
            pkg + " text=" + counts[0] + " blank=" + counts[1] + " failed=" + counts[2]
        }
    }

    private fun cut(value: String, max: Int): String {
        val flat = value.replace("\n", "\\n").trim()
        if (flat.length <= max) return flat
        return flat.take(max) + "…(cut from " + flat.length + " chars)"
    }

    private fun ago(at: Long): String =
        if (at == 0L) "never" else ((System.currentTimeMillis() - at) / 1000).toString() + "s ago"

    private fun typeName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "window"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "content"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "scroll"
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "click"
        AccessibilityEvent.TYPE_VIEW_SELECTED -> "select"
        AccessibilityEvent.TYPE_VIEW_FOCUSED -> "focus"
        else -> "type" + type
    }
}

package neth.iecal.curbox.blockers

import android.content.Context
import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.utils.DiagFile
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

    /**
     * Every counting decision, newest last, and the totals. A reel limit that never trips is either
     * a detector that answers nothing or a counter that keeps deciding "same reel", and the reason
     * was invisible before this: the counter said nothing about what decided.
     */
    private val countDecisions = ArrayDeque<String>()

    /**
     * Session start, end and resume lines, kept apart from the count decisions so a burst of them
     * cannot push the decisions out of the report. A counter that resets to zero while he scrolls
     * one app is either the process dying or the session being ended and begun again, and these
     * lines say which.
     */
    private val sessionEvents = ArrayDeque<String>()
    private var countDecisionsTotal = 0
    private var countedTotal = 0
    private var notCountedTotal = 0

    private const val MAX_RECENT_EVENTS = 20

    /** Counting decisions kept. Older ones are dropped and the report says how many. */
    private const val MAX_COUNT_DECISIONS = 60
    private const val MAX_SESSION_EVENTS = 24

    /** How often the record is written for the report in the other process. */
    private const val PUBLISH_INTERVAL_MS = 2_000L

    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** The service's own context, so this record can be published for the report in the other process. */
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastPublishAt = 0L

    @Volatile
    private var sessionCount = 0

    /** Called once when the service sets up: without it nothing can be published for the report. */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /** The reel count for the app open now, published with the rest so the report can show it. */
    fun noteSessionCount(count: Int) {
        sessionCount = count
    }

    fun sessionCountFor(context: Context): Int {
        val snap = DiagFile.latest(context, "detector")
        val line = snap?.third?.lineSequence()?.firstOrNull { it.startsWith("session-count: ") }
        if (line != null) {
            return line.removePrefix("session-count: ").trim().toIntOrNull() ?: 0
        }
        return sessionCount
    }

    /** Forgets everything recorded so far, so a report after a fix shows only what happened after it. */
    @Synchronized
    fun clear() {
        attempts.clear()
        attemptTotal = 0
        compiled.clear()
        events.clear()
        recentEvents.clear()
        countDecisions.clear()
        countDecisionsTotal = 0
        countedTotal = 0
        notCountedTotal = 0
        eventTotal = 0
        lastEventPackage = ""
        lastEventType = ""
        lastEventAt = 0L
        outcomes.clear()
        appContext?.let { DiagFile.clear(it, "detector") }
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
        publish()
    }

    /**
     * Every accessibility event from a supported app, counted before any detector runs. This is what
     * separates "the service never heard from this app" from "the service heard from it and the
     * detector found nothing".
     */
    @Synchronized
    fun recordEvent(packageName: String?, eventType: Int, rootAvailable: Boolean? = null) {
        val pkg = packageName ?: return
        if (!ReelAppConfig.watchedData.containsKey(pkg)) return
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
        publish()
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
        overOld: Boolean = false,
        rowIndex: Int? = null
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
            // Whether the page itself reported a row: the answer to whether Facebook can tell two
            // identical reels apart on this phone.
            append(" row=")
            append(rowIndex ?: "-")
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
        publish()
    }

    /**
     * One counting decision: whether the counter took this page as a new reel, and what decided it.
     * [decidedBy] is "index" or "text" for a normal decision, "first" for the first reel of a session,
     * and "none" when nothing could tell this page from the previous one.
     */
    @Synchronized
    fun recordCount(packageName: String, counted: Boolean, decidedBy: String, detail: String) {
        countDecisionsTotal++
        if (counted) countedTotal++ else notCountedTotal++
        countDecisions.addLast(
            clock.format(Date()) + " " + packageName + (if (counted) " counted" else " NOT counted") +
                " by=" + decidedBy + " " + detail
        )
        while (countDecisions.size > MAX_COUNT_DECISIONS) countDecisions.removeFirst()
        publish()
    }

    /**
     * The app was in front, its events arrived, and no page was ever read in that session.
     *
     * This is the line that makes a rule going stale loud instead of silent. It says only what was
     * seen, not why: a session spent on the home feed reads the same as a detector whose ids moved,
     * and a person reading the report can tell them apart. It is written once per session, never per
     * event, so it cannot become noise on the event thread.
     */
    @Synchronized
    fun noteNoRuleFired(packageName: String, reads: Int, pages: Int) {
        noteSession(
            "NO RULE FIRED for " + packageName + ": " + reads + " reads, " + pages +
                " produced a page this session"
        )
    }

    /** One session event: begun, ended, resumed, or the reel screen lost and found again. */
    @Synchronized
    fun noteSession(message: String) {
        sessionEvents.addLast(clock.format(Date()) + " " + message)
        while (sessionEvents.size > MAX_SESSION_EVENTS) sessionEvents.removeFirst()
        publish()
    }

    /**
     * Writes the whole record to a file for the report, at most every couple of seconds: the service
     * process is the only writer, the diagnostics screen is in another process and can read nothing
     * else, and writing on every event would put disk work on the event thread for no gain.
     */
    @Synchronized
    private fun publish() {
        val context = appContext ?: return
        val now = System.currentTimeMillis()
        if (now - lastPublishAt < PUBLISH_INTERVAL_MS) return
        lastPublishAt = now
        DiagFile.write(context, "detector", snapshotText())
    }

    private fun snapshotText(): String =
        "summary: " + summary() + "\n" +
            "session-count: " + sessionCount + "\n" +
            report()

    /** What the report shows: the service's snapshot when there is one, with its age and writer. */
    fun reportFor(context: Context): String {
        val snap = DiagFile.latest(context, "detector")
            ?: return report() + "\n(no snapshot from the accessibility service yet: this is the copy in the reporting process)\n"
        val body = snap.third.substringAfter('\n')
        return "snapshot: " + snap.first + " process, " + snap.second + "s ago\n" + body
    }

    /** The one-line verdict, read from the same snapshot. */
    fun summaryFor(context: Context): String {
        val snap = DiagFile.latest(context, "detector") ?: return summary()
        val line = snap.third.lineSequence().firstOrNull { it.startsWith("summary: ") }
        return line?.removePrefix("summary: ") ?: summary()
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

        append("\nsession events: ")
        if (sessionEvents.isEmpty()) {
            append("none recorded")
        }
        append("\n")
        for (line in sessionEvents) {
            append("  ")
            append(line)
            append('\n')
        }

        append("\ncount decisions: ")
        append(countedTotal)
        append(" counted, ")
        append(notCountedTotal)
        append(" not counted, ")
        append(countDecisionsTotal)
        append(" in total")
        if (countDecisionsTotal > MAX_COUNT_DECISIONS) {
            append(", showing the last ")
            append(MAX_COUNT_DECISIONS)
            append(" (")
            append(countDecisionsTotal - MAX_COUNT_DECISIONS)
            append(" older dropped)")
        }
        append("\n")
        if (countDecisions.isEmpty()) {
            append("  none: no reel reached the counter\n")
        } else {
            for (line in countDecisions) {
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

package neth.iecal.curbox.blockers

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import neth.iecal.curbox.utils.DiagFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The view tree of the screen a detector could not read, kept per app so a report can carry the real
 * ids and classes instead of a guess about them.
 *
 * A walk is not free, so it is bounded: an interval per app, a node cap and a line cap. The output says
 * when it was cut, so a short tree is never mistaken for a small screen.
 *
 * The capture happens in the accessibility service's process and the report is built in the app's
 * process, so each capture is also written to a file both processes read.
 *
 * Facebook needs a different cadence from every other app. Its first failure on every visit is the
 * feed, which holds no reel to find, so one capture taken at the first failure is always the wrong
 * screen. It takes a fresh tree every fifteen seconds instead, keeps the last few, and stamps each
 * with the detector's own reason, so a report taken after he played a reel carries the reel's tree as
 * well as the feed's.
 */
object ReelTreeSnapshot {

    private const val MAX_LINES = 220
    private const val MAX_NODES = 4000
    private const val MAX_TEXT = 48
    private const val INTERVAL_MS = 5 * 60_000L
    private const val MAX_APPS = 4

    /** Facebook: a fresh tree at most this often, and the last few kept rather than the newest one. */
    private const val EAGER_INTERVAL_MS = 15_000L
    private const val EAGER_KEEP = 6
    private val eagerPackages = setOf("com.facebook.katana", "com.facebook.lite")

    /** One captured tree, with the moment and the reason it was taken. */
    data class Entry(val packageName: String, val at: Long, val reason: String, val body: String)

    private val snapshots = LinkedHashMap<String, ArrayDeque<Entry>>()
    private val lastAt = HashMap<String, Long>()

    /**
     * Takes a tree for this app if its interval has passed: once every five minutes for an app that
     * keeps one, every fifteen seconds when the caller asks for it or the app is Facebook, which keeps
     * the last six.
     */
    fun maybeCapture(
        context: Context,
        packageName: String,
        root: AccessibilityNodeInfo,
        reason: String,
        eager: Boolean = false
    ) {
        val fast = eager || packageName in eagerPackages
        val interval = if (fast) EAGER_INTERVAL_MS else INTERVAL_MS
        val keep = if (fast) EAGER_KEEP else 1
        val now = System.currentTimeMillis()
        synchronized(this) {
            val previous = lastAt[packageName] ?: 0L
            if (now - previous < interval) return
            lastAt[packageName] = now
        }
        val body = try {
            walk(root)
        } catch (_: Throwable) {
            "(the tree could not be read)"
        }
        synchronized(this) {
            val kept = snapshots.getOrPut(packageName) { ArrayDeque() }
            kept.addLast(Entry(packageName, now, reason, body))
            while (kept.size > keep) kept.removeFirst()
            while (snapshots.size > MAX_APPS) {
                snapshots.remove(snapshots.keys.first())
            }
            DiagFile.write(context, "trees", text())
        }
    }

    @Synchronized
    fun clear() {
        snapshots.clear()
        lastAt.clear()
    }

    /** The record as one piece of text: every kept tree, with the time and reason it was taken. */
    @Synchronized
    fun text(): String = formatTrees(snapshots.values.flatten())

    /**
     * What the report shows: the snapshot written by either process, with its writer and age, so a
     * stale or empty record can never be mistaken for a screen with nothing in it.
     */
    fun reportFor(context: Context): String = formatReport(DiagFile.latest(context, "trees"))

    /** The same, from this process's memory only. Used when no snapshot has been written yet. */
    @Synchronized
    fun report(): String = formatReport(Triple(DiagFile.processTag(), 0L, text()))

    /** Pure, so the shape of what the report says can be tested off the device. */
    fun formatReport(snapshot: Triple<String, Long, String>?): String {
        if (snapshot == null) {
            return "none captured yet: a tree is taken the first time a detector finds nothing for an app\n"
        }
        val (process, ageSeconds, body) = snapshot
        return "snapshot: " + process + " process, " + ageSeconds + "s ago\n" + body
    }

    /** Pure, so the shape of the published record can be tested off the device. */
    fun formatTrees(entries: List<Entry>): String {
        if (entries.isEmpty()) {
            return "none captured: a tree is taken the first time a detector finds nothing for an app\n"
        }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        return buildString {
            for (entry in entries) {
                append(entry.packageName)
                append(" at ")
                append(clock.format(Date(entry.at)))
                append(" (")
                append(entry.reason)
                append("):\n")
                append(entry.body)
                append('\n')
            }
        }
    }

    private fun walk(root: AccessibilityNodeInfo): String {
        val out = StringBuilder()
        var nodes = 0
        var shown = 0
        var cut = false

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            nodes++
            if (nodes > MAX_NODES || shown >= MAX_LINES) {
                cut = true
                return
            }
            out.append("  ".repeat(depth.coerceAtMost(24)))
            out.append(describe(node))
            out.append('\n')
            shown++
            val children = try {
                node.childCount
            } catch (_: Throwable) {
                0
            }
            for (i in 0 until children) {
                if (cut) return
                val child = try {
                    node.getChild(i)
                } catch (_: Throwable) {
                    null
                } ?: continue
                try {
                    visit(child, depth + 1)
                } finally {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
        }

        visit(root, 0)
        if (cut) {
            out.append("(cut: showing the first ")
            out.append(shown)
            out.append(" of ")
            out.append(nodes)
            out.append("+ nodes, depth first)\n")
        }
        return out.toString()
    }

    private fun describe(node: AccessibilityNodeInfo): String = buildString {
        val cls = node.className?.toString()?.substringAfterLast('.') ?: "-"
        append(cls)
        append(" id=")
        append(node.viewIdResourceName ?: "-")
        val rect = android.graphics.Rect()
        try {
            node.getBoundsInScreen(rect)
            append(" [")
            append(rect.left)
            append(',')
            append(rect.top)
            append("][")
            append(rect.right)
            append(',')
            append(rect.bottom)
            append(']')
        } catch (_: Throwable) {
        }
        val text = node.text?.toString()?.replace("\n", " ")?.trim()
        if (!text.isNullOrBlank()) {
            append(" text=\"")
            append(cut(text))
            append('"')
        }
        val desc = node.contentDescription?.toString()?.replace("\n", " ")?.trim()
        if (!desc.isNullOrBlank()) {
            append(" desc=\"")
            append(cut(desc))
            append('"')
        }
        // Whether a node can be clicked is the only thing that separates a reel from a feed video in
        // Facebook Lite, where both are a "video_view" filling its parent. Recorded here so a rule
        // that needs it can be written and tested against a real dump instead of guessed.
        if (node.isClickable) {
            append(" click")
        }
        if (node.isLongClickable) {
            append(" longclick")
        }
        if (!node.isVisibleToUser) {
            append(" hidden")
        }
    }

    private fun cut(value: String): String =
        if (value.length <= MAX_TEXT) value else value.take(MAX_TEXT) + "…"
}

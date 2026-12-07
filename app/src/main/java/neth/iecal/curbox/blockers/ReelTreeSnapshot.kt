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
 * A walk is not free, so it is bounded three ways: one capture per app per interval, a node cap and
 * a line cap. The output says when it was cut, so a short tree is never mistaken for a small screen.
 *
 * The capture happens in the accessibility service's process and the report is built in the app's
 * process, so each capture is also written to a file both processes read. Keeping it in memory only
 * is why a report could say "none captured" while a detector had failed dozens of times in the other
 * process.
 */
object ReelTreeSnapshot {

    private const val MAX_LINES = 220
    private const val MAX_NODES = 4000
    private const val MAX_TEXT = 48
    private const val INTERVAL_MS = 5 * 60_000L
    private const val MAX_APPS = 4

    private class Snapshot(val at: Long, val body: String)

    private val snapshots = LinkedHashMap<String, Snapshot>()
    private val lastAt = HashMap<String, Long>()

    /** Takes a tree for this app if one has not been taken in the last five minutes. */
    @Synchronized
    fun maybeCapture(context: Context, packageName: String, root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        val previous = lastAt[packageName] ?: 0L
        if (now - previous < INTERVAL_MS) return
        lastAt[packageName] = now
        val body = try {
            walk(root)
        } catch (_: Throwable) {
            "(the tree could not be read)"
        }
        snapshots[packageName] = Snapshot(now, body)
        while (snapshots.size > MAX_APPS) {
            val oldest = snapshots.keys.first()
            snapshots.remove(oldest)
        }
        DiagFile.write(context, "trees", text())
    }

    @Synchronized
    fun clear() {
        snapshots.clear()
        lastAt.clear()
    }

    /** The record as one piece of text: every captured tree, with the time it was taken. */
    @Synchronized
    fun text(): String = formatTrees(
        snapshots.map { (pkg, snap) -> Triple(pkg, snap.at, snap.body) }
    )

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
    fun formatTrees(entries: List<Triple<String, Long, String>>): String {
        if (entries.isEmpty()) {
            return "none captured: a tree is taken the first time a detector finds nothing for an app\n"
        }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        return buildString {
            for ((pkg, at, body) in entries) {
                append(pkg)
                append(" at ")
                append(clock.format(Date(at)))
                append(":\n")
                append(body)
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
        if (!node.isVisibleToUser) {
            append(" hidden")
        }
    }

    private fun cut(value: String): String =
        if (value.length <= MAX_TEXT) value else value.take(MAX_TEXT) + "…"
}

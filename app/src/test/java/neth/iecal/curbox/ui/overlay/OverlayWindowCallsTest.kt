package neth.iecal.curbox.ui.overlay

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The crash that came from the phone: every overlay in the app touches the WindowManager through the
 * main thread, or it does not touch it at all.
 *
 * addView builds a ViewRootImpl and its Handler, and a Handler cannot exist on a thread that never
 * called Looper.prepare(). MindfulMessageOverlayManager.setupView called addView straight from a
 * coroutine on Dispatchers.IO, so turning the blocker on crashed the app on the first session start.
 * ReelsOverlayManager had the same three calls in the same shape. The fix is the main-thread hop
 * (utils/MainThread.kt and a Handler on the main looper), and these tests refuse a source file where
 * a WindowManager call sits outside one.
 *
 * The JVM suite has no Looper and no WindowManager, so it cannot make the call itself. What it can do
 * is refuse the shape of the bug, in every file of the app rather than only in ui/overlay, so the next
 * overlay written somewhere else is caught before it reaches a phone.
 */
class OverlayWindowCallsTest {

    /** A window call on anything named like a window manager. A ViewGroup's addView is not one. */
    private val windowCall = Regex(
        """\b(windowManager|wm)\s*\??\s*\.\s*(addView|removeView|updateViewLayout)\s*\("""
    )

    /** The ways this app puts work on the main thread. */
    private val hop = Regex(
        """main\.run\s*\{|\.post\s*\{|\.postDelayed\s*\(|\.postAtTime\s*\(|runOnUiThread\s*\{"""
    )

    /**
     * Files whose window calls live in private helpers that only run inside a main-Handler post.
     * Each one is listed with the reason, and [allowlistedFilesStillPostToTheMainLooper] checks that
     * the file really does post rather than trusting the name.
     */
    private val helpersCalledOnlyFromAPost = mapOf(
        "UiHiderOverlayManager.kt" to
            "apply() and clearAll() post to a Handler on the main looper, and drawOrUpdate() and " +
            "removeView() are private helpers only reached from inside those posted blocks",
        "NodePickerOverlay.kt" to
            "every public entry point (show, hide, highlight, setSelector, setInfo, setInfoVisible) " +
            "posts to a Handler on the main looper first, and addPanel(), addCapture(), " +
            "addHighlight() and removeView() are private helpers only reached from those blocks"
    )

    @Test
    fun everyWindowManagerCallRunsOnTheMainThread() {
        val sources = sourceRoots()
        assertTrue("no app sources found; tried " + sources.joinToString(", "), sources.isNotEmpty())

        val offenders = ArrayList<String>()
        var scanned = 0
        for (root in sources) {
            val files = root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".kt") }
                .sortedBy { it.path }
                .toList()
            for (file in files) {
                scanned++
                if (file.name in helpersCalledOnlyFromAPost) continue
                offenders.addAll(callsOutsideAHop(file))
            }
        }

        assertTrue("nothing was scanned, so this test would pass on an empty tree", scanned > 50)
        assertTrue(
            "these WindowManager calls are not on the main thread: " + offenders.joinToString("; "),
            offenders.isEmpty()
        )
    }

    @Test
    fun allowlistedFilesStillPostToTheMainLooper() {
        val roots = sourceRoots()
        for ((name, reason) in helpersCalledOnlyFromAPost) {
            val file = roots.asSequence()
                .flatMap { it.walkTopDown() }
                .firstOrNull { it.isFile && it.name == name }
            assertTrue("$name is allowlisted but no longer exists; remove its entry ($reason)", file != null)
            val text = file!!.readText()
            assertTrue(
                "$name is allowlisted as reaching the window only through a main-Handler post, but it " +
                    "no longer posts to one: $reason",
                text.contains("Looper.getMainLooper()") && hop.containsMatchIn(text)
            )
        }
    }

    private fun callsOutsideAHop(file: File): List<String> {
        val offenders = ArrayList<String>()
        // A hop opened on a line covers the lines after it and closes when the brace depth returns to
        // where it opened. Hops are written across several lines on purpose, so a call inside one is
        // never on the same line as the opening brace.
        val hops = ArrayDeque<Int>()
        var depth = 0
        file.readLines().forEachIndexed { index, line ->
            val code = line.substringBefore("//")
            if (windowCall.containsMatchIn(code) && hops.isEmpty()) {
                offenders.add(file.name + ":" + (index + 1) + "  " + line.trim())
            }
            depth += code.count { it == '{' } - code.count { it == '}' }
            if (hop.containsMatchIn(code)) hops.addLast(depth)
            while (hops.isNotEmpty() && depth < hops.last()) hops.removeLast()
        }
        return offenders
    }

    /** Both source roots, so the test runs from the module directory and from the repository root. */
    private fun sourceRoots(): List<File> {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java")
        )
        return candidates.filter { it.isDirectory }
    }
}

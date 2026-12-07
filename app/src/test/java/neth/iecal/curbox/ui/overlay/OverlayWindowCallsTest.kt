package neth.iecal.curbox.ui.overlay

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The crash that came from the phone: every overlay in the ui/overlay package touches the WindowManager
 * through the main-thread hop, or it does not touch it at all.
 *
 * addView builds a ViewRootImpl and its Handler, and a Handler cannot exist on a thread that never
 * called Looper.prepare(). MindfulMessageOverlayManager.setupView called addView straight from a
 * coroutine on Dispatchers.IO, so turning the blocker on crashed the app on the first session start.
 *
 * The JVM suite has no Looper and no WindowManager, so it cannot make the call itself; what it can do is
 * refuse a source file where a WindowManager call sits outside a hop. That is the shape of the bug, and
 * this test fails on exactly that shape.
 */
class OverlayWindowCallsTest {

    private val calls = listOf(
        "windowManager?.addView(",
        "windowManager?.removeView(",
        "windowManager?.updateViewLayout("
    )

    @Test
    fun everyWindowManagerCallRunsBehindTheMainThreadHop() {
        val dir = overlaySources()
        val files = dir.listFiles { file -> file.name.endsWith(".kt") }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("no overlay sources found in " + dir.absolutePath, files.isNotEmpty())

        val offenders = ArrayList<String>()
        for (file in files) {
            // A hop opened on a line covers the lines after it, and closes when the brace depth drops
            // back to where it opened. Hops are written across several lines on purpose, so a call
            // inside one is never on the same line as the opening brace.
            val hops = ArrayDeque<Int>()
            var depth = 0
            file.readLines().forEachIndexed { index, line ->
                val code = line.substringBefore("//")
                if (calls.any { code.contains(it) } && hops.isEmpty()) {
                    offenders.add(file.name + ":" + (index + 1) + "  " + line.trim())
                }
                depth += code.count { it == '{' } - code.count { it == '}' }
                if (code.contains("main.run {")) hops.addLast(depth)
                while (hops.isNotEmpty() && depth < hops.last()) hops.removeLast()
            }
        }

        assertTrue(
            "these WindowManager calls are not on the main thread: " + offenders.joinToString("; "),
            offenders.isEmpty()
        )
    }

    private fun overlaySources(): File {
        val candidates = listOf(
            File("src/main/java/neth/iecal/curbox/ui/overlay"),
            File("app/src/main/java/neth/iecal/curbox/ui/overlay")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error(
                "overlay sources not found; tried " +
                    candidates.joinToString(", ") { it.absolutePath }
            )
    }
}

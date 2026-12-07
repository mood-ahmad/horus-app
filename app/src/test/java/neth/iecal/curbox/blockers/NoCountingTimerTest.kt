package neth.iecal.curbox.blockers

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The count has no timer in it, and this fails if one comes back.
 *
 * The three-second window that held the pager path and the script path apart was replaced by
 * [PageArrivalGate], which needs no clock: an arrival ends because it was counted, not because it
 * expired. A second opinion in the form of a duration would drift out of step with the gate, and the
 * next person to read the counter would have two rules to reconcile instead of one.
 *
 * The JVM suite cannot observe a duration at work, so it refuses the shape of one: no clock in the
 * gate, no window constant in the tracker, and no reference to the object that was deleted.
 */
class NoCountingTimerTest {

    private fun source(path: String): File {
        val candidates = listOf(File(path), File("app/$path"))
        return candidates.firstOrNull { it.isFile }
            ?: error("source not found; tried " + candidates.joinToString(", ") { it.absolutePath })
    }

    @Test
    fun theArrivalGateHasNoClockInIt() {
        val lines = source("src/main/java/neth/iecal/curbox/blockers/PageArrivalGate.kt")
            .readLines()
            .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") }
        val clock = lines.filter {
            it.contains("SystemClock") || it.contains("currentTimeMillis") ||
                it.contains("nanoTime") || it.contains("elapsedRealtime")
        }
        assertTrue("the arrival gate must not read a clock: $clock", clock.isEmpty())
    }

    @Test
    fun noCountingWindowIsLeftBehind() {
        val text = source("src/main/java/neth/iecal/curbox/trackers/ReelsCountTracker.kt").readText()
        assertTrue(
            "the three-second window object is gone and must stay gone",
            !text.contains("SwipePathAgreement")
        )
        assertTrue("no counting window constant", !text.contains("WINDOW_MS"))
        assertTrue("no per-page snapshot of the swipe path", !text.contains("swipeCountedPages"))
    }
}

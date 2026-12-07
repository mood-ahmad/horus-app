package neth.iecal.curbox.remotecontrol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The report used to be cut to its last 60,000 characters, which threw away the verdict at the top and
 * kept the noisiest part of the dump. These tests pin the replacement: the verdict is never cut, a long
 * section keeps its newest lines, and every cut says how much it dropped.
 */
class ReportTrimmerTest {

    private fun report(vararg sections: Pair<String, List<String>>): String =
        sections.joinToString("\n") { (title, lines) ->
            "=== " + title + " ===\n" + lines.joinToString("\n")
        } + "\n"

    private fun decisions(count: Int): List<String> =
        (0 until count).map { "decision #" + it + " counted index=" + it }

    @Test
    fun aReportThatFitsIsSentUntouched() {
        val small = report(
            "VERDICT" to listOf("live update: allowed", "package: dev.mhmdahmd.horus"),
            "REEL DETECTORS" to decisions(5)
        )

        assertTrue(ReportTrimmer.trim(small, 60_000) == small)
    }

    @Test
    fun theVerdictSurvivesAReportThatDoesNotFit() {
        val big = report(
            "VERDICT" to listOf("live update: allowed", "reel blocker gate: master switch is off"),
            "REEL DETECTORS" to decisions(4000)
        )

        val text = ReportTrimmer.trim(big, 4000)

        assertTrue(text.length <= 4000)
        assertTrue(text, text.contains("=== VERDICT ==="))
        assertTrue(text, text.contains("live update: allowed"))
        assertTrue(text, text.contains("reel blocker gate: master switch is off"))
    }

    @Test
    fun aLongSectionKeepsItsNewestLinesNotItsOldest() {
        val big = report(
            "VERDICT" to listOf("live update: allowed"),
            "REEL DETECTORS" to decisions(4000)
        )

        val text = ReportTrimmer.trim(big, 4000)

        assertTrue(text, text.contains("decision #3999"))
        assertFalse(text, text.contains("decision #2000"))
    }

    @Test
    fun everyCutSaysHowManyLinesItDropped() {
        val big = report(
            "VERDICT" to listOf("live update: allowed"),
            "REEL DETECTORS" to decisions(4000)
        )

        val text = ReportTrimmer.trim(big, 4000)

        assertTrue(text, text.contains("showing the last "))
        assertTrue(text, text.contains(" of 4000 lines of this section"))
        assertTrue(text, text.contains("report trimmed to fit"))
    }

    @Test
    fun twoLongSectionsBothKeepTheirEnds() {
        val big = report(
            "VERDICT" to listOf("live update: allowed"),
            "REEL DETECTORS" to decisions(2000),
            "VIEW TREES" to (0 until 2000).map { "tree node #" + it }
        )

        val text = ReportTrimmer.trim(big, 8000)

        assertTrue(text.length <= 8000)
        assertTrue(text, text.contains("decision #1999"))
        assertTrue(text, text.contains("tree node #1999"))
    }
}

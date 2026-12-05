package neth.iecal.curbox.anti_stimulants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MindfulDiagnosticsTest {

    @Test
    fun statusRoundTripsKeyValueLines() {
        val parsed = MindfulDiagnostics.parseStatus(
            "overlayReady=true\nsetupError=none\n\nbroken line\ntargets=a.b,c.d\n"
        )
        assertEquals("true", parsed["overlayReady"])
        assertEquals("none", parsed["setupError"])
        assertEquals("a.b,c.d", parsed["targets"])
        assertEquals(3, parsed.size)
    }

    @Test
    fun emptyStatusParsesToNothing() {
        assertTrue(MindfulDiagnostics.parseStatus("").isEmpty())
    }

    @Test
    fun trimKeepsTheNewestLines() {
        val lines = (1..(MindfulDiagnostics.MAX_LOG_LINES + 25)).map { "line $it" }
        val kept = MindfulDiagnostics.trim(lines)
        assertEquals(MindfulDiagnostics.MAX_LOG_LINES, kept.size)
        assertEquals("line " + (MindfulDiagnostics.MAX_LOG_LINES + 25), kept.last())
    }

    @Test
    fun shortLogIsLeftAlone() {
        val lines = listOf("a", "b")
        assertEquals(lines, MindfulDiagnostics.trim(lines))
    }

    @Test
    fun decisionLineCarriesTimePackageTypeAndReason() {
        val line = MindfulDiagnostics.formatLine(0L, "com.facebook.katana", "WINDOW_STATE_CHANGED", "waiting 300s")
        assertTrue(line.contains("com.facebook.katana"))
        assertTrue(line.contains("WINDOW_STATE_CHANGED"))
        assertTrue(line.endsWith("waiting 300s"))
    }
}

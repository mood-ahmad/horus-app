package neth.iecal.curbox.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagRedactorTest {

    @Test
    fun masksCredentialAssignmentsAndKeepsTheKey() {
        val out =
            DiagRedactor.redact(
                "connecting with password=hunter2 and user=bob"
            )

        assertTrue(out.contains("password=" + DiagRedactor.MARKER))
        assertFalse(out.contains("hunter2"))
        assertTrue(out.contains("user=bob"))
    }

    @Test
    fun masksTheDefaultAdminPassword() {
        val out =
            DiagRedactor.redact(
                "WARN signaling admin password is still the default admin123"
            )

        assertFalse(out.contains("admin123"))
        assertTrue(out.contains("password is still the default " + DiagRedactor.MARKER))
    }

    @Test
    fun masksFlagValuesAndKeepsTheFlag() {
        val out =
            DiagRedactor.redact(
                "signaling --device-secret 9f8e7d6c5b4a --port 8080"
            )

        assertFalse(out.contains("9f8e7d6c5b4a"))
        assertTrue(out.contains("--device-secret " + DiagRedactor.MARKER))
        assertTrue(out.contains("--port 8080"))
    }

    @Test
    fun masksBearerTokens() {
        val out =
            DiagRedactor.redact(
                "Authorization: Bearer abc123def456"
            )

        assertFalse(out.contains("abc123def456"))
        assertTrue(out.contains(DiagRedactor.MARKER))
    }

    @Test
    fun doesNotMangleOrdinaryProse() {
        val line =
            "E/Relay: token expired while reconnecting, will retry"

        assertEquals(line, DiagRedactor.redact(line))
    }

    @Test
    fun masksTheAdminPairForm() {
        val out =
            DiagRedactor.redact(
                "open http://127.0.0.1:8080 with admin:secretpw"
            )

        assertFalse(out.contains("secretpw"))
        assertTrue(out.contains("admin:" + DiagRedactor.MARKER))
    }

    @Test
    fun masksKnownSecretValuesAnywhere() {
        val out =
            DiagRedactor.redact(
                "START_ATTEMPT key 0123456789abcdef ok",
                listOf("0123456789abcdef")
            )

        assertFalse(out.contains("0123456789abcdef"))
        assertTrue(out.contains(DiagRedactor.MARKER))
    }

    @Test
    fun masksTheTunnelHostButKeepsTheScheme() {
        val out =
            DiagRedactor.redact(
                "PUBLIC_URL=https://cingular-barriers-portion-personality.trycloudflare.com"
            )

        assertTrue(out.contains("https://cin" + DiagRedactor.MARKER + ".trycloudflare.com"))
        assertFalse(out.contains("cingular-barriers-portion-personality"))
    }

    @Test
    fun masksPublicUrlEvenWhenTheProviderChanges() {
        val out =
            DiagRedactor.redact(
                "PUBLIC_URL=https://abcdefghijkl.example.net/live"
            )

        assertTrue(out.contains("https://abc" + DiagRedactor.MARKER + ".example.net/live"))
        assertFalse(out.contains("abcdefghijkl"))
    }

    @Test
    fun leavesOrdinaryLinesAlone() {
        val line =
            "SIGNALING_READY=1 AGENT_READY=1 LOCAL_URL=http://127.0.0.1:8080"

        assertEquals(line, DiagRedactor.redact(line))
    }

    @Test
    fun doesNotTruncateErrors() {
        val line =
            "E/Engine: java.io.IOException: Stream closed. at AdbStream.read(AdbStream.java:120)"

        assertEquals(line, DiagRedactor.redact(line))
    }

    @Test
    fun isIdempotent() {
        val once =
            DiagRedactor.redact(
                "password=hunter2 PUBLIC_URL=https://abcdefghij.example.net"
            )

        assertEquals(once, DiagRedactor.redact(once))
    }

    @Test
    fun survivesOddInput() {
        assertEquals("", DiagRedactor.redact(""))
        assertEquals("password=", DiagRedactor.redact("password="))
        assertEquals("===", DiagRedactor.redact("==="))
    }
}

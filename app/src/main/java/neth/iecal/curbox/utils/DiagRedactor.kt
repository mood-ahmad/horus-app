package neth.iecal.curbox.utils

/**
 * Masks secrets and the public tunnel address in the diagnostic text the app shows and copies.
 *
 * Redaction happens at read time, on the way into the on-screen diagnostics, so the log files
 * themselves keep their full content. Third-party binaries (cloudflared, webrtc-signaling, the
 * agent) write those files and are not ours to change.
 *
 * Rules:
 *  - Known secret values are replaced literally, wherever they appear.
 *  - A credential assignment (`password=...`, `secret: ...`) keeps its key and loses its value.
 *  - A command-line flag (`--password ...`, `-device-secret ...`) keeps the flag, loses the value.
 *  - The default signaling admin password is always masked, even with no secret list.
 *  - The public tunnel URL keeps its scheme and the first three characters of its host, and loses
 *    the rest. The full URL stays available wherever the app legitimately hands it over.
 *
 * Lines are never shortened and the masking never throws: on unexpected input the original text is
 * returned unchanged, so a diagnostic can never break because of it.
 */
object DiagRedactor {

    const val MARKER = "[REDACTED]"

    /** Defaults that must never appear in text we show, whatever the configuration says. */
    private val BUILT_IN_SECRETS = listOf("admin123")

    /** Shorter values are not masked: they would redact ordinary words instead of secrets. */
    private const val MIN_SECRET_LENGTH = 4

    private val ASSIGNMENT = Regex(
        "(?i)\\b(password|passwd|pwd|secret|token|api[_-]?key|device[-_]secret)" +
            "(\\s*[=:]\\s*)(\\S+)"
    )

    private val FLAG = Regex(
        "(?i)(--?[a-z0-9-]*(?:password|secret|token|key)[a-z0-9-]*[ \\t]+)(\\S+)"
    )

    private val BEARER = Regex("(?i)\\b(bearer[ \\t]+)(\\S+)")

    private val ADMIN_PAIR = Regex("(?i)\\badmin\\s*[:/]\\s*\\S+")

    /** Any host under a quick tunnel, with or without a path or query. */
    private val TUNNEL_URL = Regex(
        "(?i)(https?://)([a-z0-9][a-z0-9-]{0,2})[a-z0-9.-]*\\.trycloudflare\\.com"
    )

    /** The value of a PUBLIC_URL= line, whatever the tunnel provider happens to be. */
    private val PUBLIC_URL_LINE = Regex("(?im)^(.*\\bPUBLIC_URL=)(\\S+)")

    private val URL = Regex("(?i)(https?://)([a-z0-9](?:[a-z0-9-]*[a-z0-9])?)(\\.[a-z0-9.-]+)(\\S*)")

    fun redact(
        text: String,
        extraSecrets: Collection<String> = emptyList()
    ): String {
        if (text.isEmpty()) {
            return text
        }

        return try {
            var out =
                text

            for (
                secret in extraSecrets + BUILT_IN_SECRETS
            ) {
                val value =
                    secret.trim()

                if (value.length >= MIN_SECRET_LENGTH) {
                    out =
                        out.replace(
                            value,
                            MARKER
                        )
                }
            }

            out =
                ASSIGNMENT.replace(out) { match ->
                    match.groupValues[1] +
                        match.groupValues[2] +
                        MARKER
                }

            out =
                FLAG.replace(out) { match ->
                    match.groupValues[1] +
                        MARKER
                }

            out =
                BEARER.replace(out) { match ->
                    match.groupValues[1] +
                        MARKER
                }

            out =
                ADMIN_PAIR.replace(out) {
                    "admin:" + MARKER
                }

            out =
                TUNNEL_URL.replace(out) { match ->
                    match.groupValues[1] +
                        match.groupValues[2] +
                        MARKER +
                        ".trycloudflare.com"
                }

            out =
                PUBLIC_URL_LINE.replace(out) { match ->
                    match.groupValues[1] +
                        maskUrl(match.groupValues[2])
                }

            out
        } catch (
            t: Throwable
        ) {
            text
        }
    }

    /**
     * Keeps the scheme and the first three characters of the host, masks the rest of the host and
     * keeps any path, so the line still identifies which tunnel it was without handing it over.
     */
    private fun maskUrl(
        url: String
    ): String {
        if (url.contains(MARKER)) {
            return url
        }

        val match =
            URL.matchEntire(url) ?: return MARKER

        val scheme =
            match.groupValues[1]

        val firstLabel =
            match.groupValues[2]

        val restOfHost =
            match.groupValues[3]

        val tail =
            match.groupValues[4]

        val kept =
            if (firstLabel.length <= 3) {
                MARKER
            } else {
                firstLabel.take(3) + MARKER
            }

        return scheme + kept + restOfHost + tail
    }
}

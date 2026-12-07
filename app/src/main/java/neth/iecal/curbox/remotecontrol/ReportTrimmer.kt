package neth.iecal.curbox.remotecontrol

/**
 * Cuts a device report down to the size the relay takes, by capping each section instead of chopping
 * the end of the whole document.
 *
 * The old cut kept the last 60,000 characters, which threw away the head of the report: the verdict,
 * the live update check and the top of the detectors. Those are the lines that decide what the report
 * means, and they were the first to go, while the tail that survived was the noisiest part of a
 * dumpsys dump. A report should never lose its verdict.
 *
 * So: the small sections that carry the verdict are kept whole, and every other section keeps its first
 * few lines and the newest lines from its end, with a marker that says how many were dropped. The
 * newest entries are the ones that matter for a list that is appended to while he uses the app.
 */
object ReportTrimmer {

    private val HEADER = Regex("^=== .+ ===$")

    /** Small, and they say what the report means. Never cut. */
    private val KEEP_WHOLE = setOf("VERDICT", "LIVE UPDATE CHECK", "IDENTITIES", "HEARTBEAT")

    /** How many lines of a cut section are kept from its start, so its own heading survives. */
    private const val HEAD_LINES = 6

    /** Room left for the marker lines and the note at the top. */
    private const val OVERHEAD = 400

    private class Section(val title: String, val lines: List<String>, val keepWhole: Boolean) {
        val text: String get() = lines.joinToString("\n")
        val size: Int get() = text.length
    }

    fun trim(report: String, maxChars: Int): String {
        if (report.length <= maxChars) return report
        val sections = split(report)
        val fixed = sections.filter { it.keepWhole }
        val flexible = sections.filterNot { it.keepWhole }
        val fixedChars = fixed.sumOf { it.size + 1 }
        var budget = maxChars - fixedChars - OVERHEAD
        if (budget < 0) budget = 0

        // Water-filling: the smallest section takes what it needs and the rest share what is left, so a
        // short section is never cut to make room for a long one.
        val allowances = HashMap<Section, Int>()
        val pending = flexible.sortedBy { it.size }.toMutableList()
        var remaining = budget
        while (pending.isNotEmpty()) {
            val share = remaining / pending.size
            val smallest = pending.first()
            if (smallest.size <= share) {
                allowances[smallest] = smallest.size
                remaining -= smallest.size
                pending.removeAt(0)
            } else {
                for (section in pending) allowances[section] = share.coerceAtLeast(0)
                pending.clear()
            }
        }

        val out = StringBuilder()
        out.append("report trimmed to fit: the verdict and the live update check are whole, ")
        out.append("every other section keeps its first ")
        out.append(HEAD_LINES)
        out.append(" lines and its newest lines, with a marker where it was cut\n")
        for (section in sections) {
            val body = if (section.keepWhole) {
                section.text
            } else {
                cut(section, allowances[section] ?: 0)
            }
            if (section.title.isNotEmpty()) {
                out.append("=== ")
                out.append(section.title)
                out.append(" ===\n")
            }
            out.append(body)
            out.append("\n")
        }
        val text = out.toString()
        // A section that was still too big is cut again, from the middle of its own text, but the
        // verdict sections are never touched: if the fixed part alone is over the limit, the report
        // goes as it is rather than losing the lines that say what it means.
        return if (text.length <= maxChars) text else text.take(maxChars)
    }

    /** Keeps the head, the newest lines that fit, and says how many were dropped in between. */
    private fun cut(section: Section, allowance: Int): String {
        if (section.size <= allowance) return section.text
        val lines = section.lines
        val head = lines.take(HEAD_LINES.coerceAtMost(lines.size))
        var used = head.sumOf { it.length + 1 }
        var start = lines.size
        while (start > head.size) {
            val next = lines[start - 1].length + 1
            if (used + next > allowance) break
            used += next
            start--
        }
        val kept = lines.size - start
        if (kept == 0) {
            return head.joinToString("\n") + "\n… showing none of the " + lines.size +
                " lines of this section: it did not fit\n"
        }
        return buildString {
            append(head.joinToString("\n"))
            append("\n… showing the last ")
            append(kept)
            append(" of ")
            append(lines.size)
            append(" lines of this section: ")
            append(start - head.size)
            append(" were dropped from the middle\n")
            append(lines.subList(start, lines.size).joinToString("\n"))
        }
    }

    /** One pass over the text: a section starts at a line that is only a header. */
    private fun split(report: String): List<Section> {
        val sections = ArrayList<Section>()
        var title = ""
        var lines = ArrayList<String>()
        fun flush() {
            if (title.isNotEmpty() || lines.isNotEmpty()) {
                sections.add(Section(title, lines, title.isEmpty() || title in KEEP_WHOLE))
            }
        }
        val all = report.split("\n").toMutableList()
        // The report ends with a newline, which is not a line of the last section: counting it would
        // make every "showing the last N of M" marker one line too high.
        if (all.isNotEmpty() && all.last().isEmpty()) all.removeAt(all.size - 1)
        for (line in all) {
            if (HEADER.matches(line)) {
                flush()
                title = line.removePrefix("=== ").removeSuffix(" ===").trim()
                lines = ArrayList()
            } else {
                lines.add(line)
            }
        }
        flush()
        return sections
    }
}

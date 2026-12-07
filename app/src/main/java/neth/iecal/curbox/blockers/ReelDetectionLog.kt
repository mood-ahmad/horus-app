package neth.iecal.curbox.blockers

/**
 * The last few reel detection attempts, so a dump from a phone can say which app's detector
 * answered and which one returned nothing.
 *
 * Every supported app runs its own script, and a script that finds nothing returns null, which is
 * indistinguishable from a detector that never ran. This keeps the last [MAX] attempts in memory
 * only: nothing is written to disk, nothing is sent anywhere, and it is read back only when the
 * diagnostics screen builds its Settings dump. It costs one short string per reel event.
 */
object ReelDetectionLog {

    private const val MAX = 20

    private val entries = ArrayDeque<String>()

    /** One attempt: whether the package has a compiled script, and what the detector returned. */
    @Synchronized
    fun record(packageName: String, scriptCompiled: Boolean, detection: ReelDetection?) {
        val result = when {
            !scriptCompiled -> "script=missing"
            detection == null -> "result=null"
            detection.comparator.isBlank() -> "result=blank"
            else -> "result=text"
        }
        val position = detection?.position
        val text = detection?.comparator
            ?.replace("\n", " ")
            ?.trim()
            ?.take(60)
            .orEmpty()
        val line = buildString {
            append(packageName)
            append(' ')
            append(result)
            if (detection != null) {
                append(" pos=")
                append(position ?: "none")
            }
            if (text.isNotEmpty()) {
                append(" text=\"")
                append(text)
                append('"')
            }
        }
        entries.addLast(line)
        while (entries.size > MAX) entries.removeFirst()
    }

    /** The attempts, newest last, or a single line when there have been none since the service started. */
    @Synchronized
    fun report(): String =
        if (entries.isEmpty()) {
            "no reel events since the accessibility service started"
        } else {
            entries.joinToString("\n")
        }

    /**
     * One line per app that has been seen, counting what its detector answered. Used for the verdict
     * at the top of a report, so a glance says which apps answer and which do not.
     */
    @Synchronized
    fun summary(): String {
        if (entries.isEmpty()) return "no reel events since the accessibility service started"
        val totals = LinkedHashMap<String, IntArray>() // [text, blank, null, missing]
        for (line in entries) {
            val pkg = line.substringBefore(' ')
            val bucket = when {
                line.contains("result=text") -> 0
                line.contains("result=blank") -> 1
                line.contains("script=missing") -> 3
                else -> 2
            }
            totals.getOrPut(pkg) { IntArray(4) }[bucket]++
        }
        return totals.entries.joinToString("; ") { (pkg, counts) ->
            pkg + " text=" + counts[0] + " blank=" + counts[1] +
                " null=" + counts[2] + (if (counts[3] > 0) " no-script=" + counts[3] else "")
        }
    }

    /** Forgets the attempts, so a report read after a fix only shows what happened after it. */
    @Synchronized
    fun clear() {
        entries.clear()
    }
}

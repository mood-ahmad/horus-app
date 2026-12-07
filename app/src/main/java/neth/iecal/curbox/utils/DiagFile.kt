package neth.iecal.curbox.utils

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Records written by one process and read by another.
 *
 * The accessibility service runs in its own process (`:app_blocker_service`), so every counter it
 * keeps in memory is invisible to the diagnostics screen, which runs in the main process: two
 * objects with the same name in two processes, one of them never written to. Each recorder publishes
 * a small text snapshot here and the report reads the freshest one from either process, saying which
 * process wrote it and how long ago. A record that is silently stale is as misleading as one that is
 * silently empty, which is the mistake this exists to stop repeating.
 */
object DiagFile {

    private const val DIR = "diag"

    /** "svc" for the accessibility service process, "main" for the app's own process. */
    fun processTag(): String = try {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            ""
        }
        if (name.endsWith(":app_blocker_service")) "svc" else "main"
    } catch (_: Throwable) {
        "main"
    }

    private fun dir(context: Context) = File(context.applicationContext.filesDir, DIR)

    private fun file(context: Context, base: String, tag: String) =
        File(dir(context), base + "-" + tag + ".txt")

    /**
     * One writer thread, so a record never blocks the accessibility event thread with disk work and
     * two records cannot interleave inside the same file.
     */
    private val writer: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "horus-diag").apply { isDaemon = true }
        }

    /** Queues the snapshot; it is written whole, through a temporary file, so a reader never sees half. */
    fun write(context: Context, base: String, text: String) {
        val app = context.applicationContext
        try {
            writer.execute { writeNow(app, base, text) }
        } catch (_: Throwable) {
        }
    }

    private fun writeNow(context: Context, base: String, text: String) {
        try {
            val dir = dir(context)
            if (!dir.exists()) dir.mkdirs()
            val target = file(context, base, processTag())
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    /** The freshest snapshot of this record from either process: process, age in seconds, text. */
    fun latest(context: Context, base: String): Triple<String, Long, String>? {
        val mineTag = processTag()
        val otherTag = if (mineTag == "svc") "main" else "svc"
        val mine = snapshot(context, base, mineTag)
        val other = snapshot(context, base, otherTag)
        return when {
            mine != null && (other == null || mine.second <= other.second) ->
                Triple(mineTag, mine.second, mine.third)
            other != null -> Triple(otherTag, other.second, other.third)
            else -> null
        }
    }

    private fun snapshot(context: Context, base: String, tag: String): Triple<String, Long, String>? = try {
        val f = file(context, base, tag)
        if (!f.exists()) {
            null
        } else {
            val age = (System.currentTimeMillis() - f.lastModified()) / 1000
            Triple(tag, age, f.readText())
        }
    } catch (_: Throwable) {
        null
    }

    fun clear(context: Context, base: String) {
        try {
            file(context, base, processTag()).delete()
        } catch (_: Throwable) {
        }
    }
}

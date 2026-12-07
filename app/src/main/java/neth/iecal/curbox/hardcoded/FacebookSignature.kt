package neth.iecal.curbox.hardcoded

import android.content.Context
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The words Facebook prints on its own reel surface, and where the app gets them.
 *
 * The built-in list is the base and the whole detector works on it alone: it ships in the APK, it
 * needs no network and no stored state, and a phone that has never reached anything behaves exactly
 * as this build shipped. A signature file can only add to that list. Nothing here can remove or
 * replace a built-in word, so a stale cache, an unreachable server or a malformed answer leaves the
 * app as it was.
 *
 * What the fetch is, when [SIGNATURE_URL] is set: one unauthenticated GET, no body, no query
 * parameters, no custom headers, at most once every six hours, on a background thread, three
 * seconds to connect and three to read, and no retry. It carries no device id, no relay key, no
 * install id, no usage data and nothing about which apps are installed or opened. Nothing waits for
 * it: if it has not answered when a reel is on screen, the built-in words are what run.
 *
 * [SIGNATURE_URL] is empty in this build, which means the app makes no request for this at all. A
 * route has to exist before that constant changes.
 */
object FacebookSignature {

    /**
     * The shipped words, matched whole and in lower case, never as part of a sentence.
     *
     * The first one is from his own capture: `Button [51,93][1023,2091] desc="مقطع ريلز"`, Arabic
     * UI, a reel playing, 2026-12-07 10:32:06. The rest are the other forms the app prints and the
     * English brand word.
     */
    val BUILT_IN: List<String> = listOf("مقطع ريلز", "ريلز", "reels", "reel")

    /**
     * Where a signature file would be served from. Empty on purpose: no route exists yet, and this
     * build makes no request for it. The file it expects is a JSON object with one "labels" array
     * of strings.
     */
    const val SIGNATURE_URL = ""

    private const val PREFS = "fb_signature"
    private const val KEY_LABELS = "labels"
    private const val KEY_LAST_ATTEMPT = "last_attempt"

    /** One attempt per six hours is enough for a word list that changes at most with a Facebook release. */
    private const val REFRESH_INTERVAL_MS = 6 * 60 * 60 * 1000L

    /** Short enough that nothing is ever waiting on it, and a slow network is just a silent miss. */
    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val READ_TIMEOUT_MS = 3_000

    private const val MAX_BODY_CHARS = 8 * 1024
    private const val MAX_REMOTE_LABELS = 40
    private const val MAX_LABEL_CHARS = 64

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "fb-signature").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val fetching = AtomicBoolean(false)

    /** Built-in words first, then whatever a signature file added. Never empty. */
    fun labels(context: Context): List<String> = merge(BUILT_IN, cached(context))

    /**
     * Asks for a signature file in the background and hands the caller the new list if one arrived.
     * Returns immediately in every case. Silent on every failure: no error, no retry, no report.
     */
    fun refresh(context: Context, onUpdated: (List<String>) -> Unit) {
        if (SIGNATURE_URL.isBlank()) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_ATTEMPT, 0L) < REFRESH_INTERVAL_MS) return
        if (!fetching.compareAndSet(false, true)) return
        try {
            worker.execute {
                try {
                    val remote = fetch()
                    prefs.edit().putLong(KEY_LAST_ATTEMPT, now).apply()
                    if (remote.isNotEmpty()) {
                        prefs.edit().putString(KEY_LABELS, remote.joinToString("\n")).apply()
                        onUpdated(merge(BUILT_IN, remote))
                    }
                } catch (error: Throwable) {
                    // A signature file that is missing, slow, unreadable or wrong is not an event:
                    // the built-in words stay in force and nothing is shown, logged or retried.
                } finally {
                    fetching.set(false)
                }
            }
        } catch (error: Throwable) {
            fetching.set(false)
        }
    }

    /** The built-in words plus the stored ones, lower-cased and without duplicates. */
    internal fun merge(builtIn: List<String>, remote: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (label in builtIn) normalize(label)?.let { out.add(it) }
        var added = 0
        for (label in remote) {
            if (added >= MAX_REMOTE_LABELS) break
            val clean = normalize(label) ?: continue
            if (out.add(clean)) added++
        }
        return out.toList()
    }

    /**
     * The form the script compares against: trimmed and lower-cased, or null for anything that is
     * not a word a label could be. A newline or a control character would let one entry pose as
     * several, and an over-long one is not a label at all.
     */
    internal fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LABEL_CHARS) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed.lowercase()
    }

    /** Reads `{"labels": ["..."]}`. Anything else, including a truncated or oversized body, is empty. */
    internal fun parse(body: String): List<String> {
        if (body.isEmpty() || body.length > MAX_BODY_CHARS) return emptyList()
        val root = try {
            JsonParser.parseString(body)
        } catch (error: Exception) {
            return emptyList()
        }
        if (!root.isJsonObject) return emptyList()
        val labels = root.asJsonObject.get("labels") ?: return emptyList()
        if (!labels.isJsonArray) return emptyList()
        val out = ArrayList<String>()
        for (item in labels.asJsonArray) {
            if (out.size >= MAX_REMOTE_LABELS) break
            if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) continue
            normalize(item.asString)?.let { out.add(it) }
        }
        return out
    }

    private fun cached(context: Context): List<String> {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LABELS, null)
            ?: return emptyList()
        return stored.split("\n").filter { it.isNotBlank() }
    }

    private fun fetch(): List<String> {
        val connection = (URL(SIGNATURE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return emptyList()
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(MAX_BODY_CHARS)
                var read = 0
                while (read < MAX_BODY_CHARS) {
                    val count = reader.read(buffer, read, MAX_BODY_CHARS - read)
                    if (count <= 0) break
                    read += count
                }
                String(buffer, 0, read)
            }
            return parse(body)
        } finally {
            connection.disconnect()
        }
    }
}

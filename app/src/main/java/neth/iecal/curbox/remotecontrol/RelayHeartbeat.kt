package neth.iecal.curbox.remotecontrol

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.utils.DiagFile
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reports this phone to the Horus relay (Cloudflare worker, see relay/API.md)
 * every 30 seconds and runs the START / STOP command the relay hands back.
 *
 * Runs in the app process, not in the engine, so it keeps reporting while the
 * engine is stopped and can start it again. Disabled when no device key was
 * compiled in (HORUS_RELAY_KEY), so builds without the secret behave as before.
 * Existing email commands are untouched.
 */
object RelayHeartbeat {

    private const val TAG = "RelayHeartbeat"
    private const val PREFS = "horus_relay"
    private const val TICK_MS = 30_000L
    private const val MIN_GAP_MS = 2_000L
    private const val HTTP_TIMEOUT_MS = 10_000
    private const val START_WAIT_MS = 90_000L
    private const val STOP_WAIT_MS = 30_000L
    private const val MAX_HANDLED = 32

    /** Attempts kept for the report. Older ones are dropped, and the report says how many. */
    private const val MAX_ATTEMPTS = 60

    /** The report route the owner reads, and how much of a report is sent in one body. */
    private const val PATH_REPORT = "/api/device/report"
    private const val MAX_REPORT_CHARS = 60_000

    /** A loop that has made no attempt for this long is treated as dead and may be started again. */
    private const val STALE_LOOP_MS = 10 * 60_000L

    private val started = AtomicBoolean(false)

    /**
     * What the last attempt did, for the device report. The heartbeat is the one thing whose silence
     * is invisible: the phone looks fine, the relay says offline, and nothing on the phone says why.
     */
    @Volatile
    private var lastAttemptAt = 0L

    @Volatile
    private var lastCode = 0

    @Volatile
    private var lastError = ""

    @Volatile
    private var beatsSent = 0L

    /** Every attempt, newest last, with the code and the error text it got. */
    private val attempts = ArrayDeque<String>()

    @Volatile
    private var attemptTotal = 0L

    @Volatile
    private var failures = 0L

    private val clock =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

    /**
     * The heartbeat, in full: whether the loop is running, what it last did, and every attempt with
     * its code and error. A heartbeat that is accepted now but failed four times an hour ago is a
     * phone that is about to go missing, and the last line alone cannot show that.
     */
    fun diagnostics(): String {
        val age = if (lastAttemptAt == 0L) {
            "never"
        } else {
            ((System.currentTimeMillis() - lastAttemptAt) / 1000).toString() + "s ago"
        }
        return buildString {
            append("enabled=")
            append(isEnabled())
            append(" loop=")
            append(if (started.get()) "running" else "not started")
            append(" sent=")
            append(beatsSent)
            append(" last attempt=")
            append(age)
            append(" last code=")
            append(if (lastCode == 0) "none" else lastCode.toString())
            append(" last error=")
            append(if (lastError.isEmpty()) "none" else lastError)
            append('\n')
            append("attempts: ")
            append(attemptTotal)
            append(", ")
            append(failures)
            append(" failed")
            if (attemptTotal > MAX_ATTEMPTS) {
                append(", showing the last ")
                append(MAX_ATTEMPTS)
                append(" (")
                append(attemptTotal - MAX_ATTEMPTS)
                append(" older dropped)")
            } else {
                append(", showing all")
            }
            append('\n')
            var any = false
            synchronized(attempts) {
                for (line in attempts) {
                    append("  ")
                    append(line)
                    append('\n')
                    any = true
                }
            }
            if (!any) {
                append("  none recorded\n")
            }
        }
    }

    /** The heartbeat as the report sees it, from whichever process recorded it last. */
    fun diagnosticsFor(context: Context): String {
        val snap = DiagFile.latest(context, "heartbeat")
            ?: return diagnostics() + "\n(no heartbeat snapshot written by any process yet)\n"
        return "snapshot: " + snap.first + " process, " + snap.second + "s ago\n" + snap.third
    }

    /**
     * Uploads one report to the relay for the owner to read. Called only when he taps the button:
     * nothing is ever sent on a timer. The body is capped, and a report over the cap goes as its tail
     * with a line saying so, so a long report is never silently shortened.
     */
    fun uploadReport(context: Context, report: String): String {
        if (!isEnabled()) {
            return "not sent: this build has no relay url or device key"
        }
        // Sections are capped, not the document: cutting the last 60,000 characters threw away the
        // verdict at the top and kept the noisiest part of the dump.
        val text = ReportTrimmer.trim(report, MAX_REPORT_CHARS)
        val payload = JSONObject()
            .put("deviceId", deviceId(context))
            .put("report", text)
        var result = postOnce(context, PATH_REPORT, payload)
        var enrolled = false
        if (result.code == 401) {
            // The report route refuses the key compiled into the build on purpose: a report belongs
            // to one device, so only that device's own key is accepted. Enroll once, then retry the
            // same body.
            val justEnrolled = try {
                kotlinx.coroutines.runBlocking {
                    if (RelayCredentials.hasOwnKey(context)) {
                        RelayCredentials.reenroll(context)
                    } else {
                        RelayCredentials.enrollIfNeeded(context)
                    }
                }
            } catch (_: Throwable) {
                false
            }
            enrolled = justEnrolled
            if (!justEnrolled) {
                return "not sent: this install has no key of its own yet, and the report route " +
                    "refuses the shared one. Enrollment happens with the heartbeat, so try again " +
                    "in a minute."
            }
            result = postOnce(context, PATH_REPORT, payload)
        }
        if (result.code !in 200..299) {
            // The relay's own words, not a bare code: he reads this line out to me.
            val reason = relayReason(result.error)
            return "not sent" + (if (enrolled) " even after enrolling" else "") +
                ": HTTP " + result.code + " on " + PATH_REPORT +
                (if (reason.isBlank()) "" else " - " + reason) +
                " (device " + deviceId(context).take(8) + ")"
        }
        val reply = result.reply ?: return "not sent: the reply was not JSON"
        return if (reply.optBoolean("ok")) {
            "sent: id=" + reply.optString("id", "?") + ", " + text.length + " characters"
        } else {
            "refused by the relay: " + reply.optString("error", "no reason given")
        }
    }

    /** The relay's own error text, out of its JSON reply, or the reply itself when it is not JSON. */
    private fun relayReason(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val error = JSONObject(body).optString("error", "")
            if (error.isNotBlank()) error else body.trim().take(200)
        } catch (_: Throwable) {
            body.trim().take(200)
        }
    }

    /**
     * One attempt: where it went, the code it got, and the error text when it did not succeed.
     * Code 0 means no reply at all, which is what a dead network or a killed process looks like.
     */
    private fun noteAttempt(context: Context, path: String, code: Int, error: String) {
        lastAttemptAt = System.currentTimeMillis()
        lastCode = code
        lastError = if (code in 200..299) "" else error.take(160)
        if (code in 200..299) {
            beatsSent++
        }
        val line = clock.format(java.util.Date()) +
            " " + path +
            " -> " + (if (code == 0) "no reply" else code.toString()) +
            (if (error.isBlank()) "" else " \"" + error.replace("\n", " ").take(160) + "\"")
        synchronized(attempts) {
            attemptTotal++
            if (code !in 200..299) {
                failures++
            }
            attempts.addLast(line)
            while (attempts.size > MAX_ATTEMPTS) {
                attempts.removeFirst()
            }
        }
        // Published for the report, which may be assembled in another process.
        DiagFile.write(context, "heartbeat", diagnostics())
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val handled = LinkedHashSet<String>()

    fun isEnabled(): Boolean =
        RelayCredentials.compiledKey().isNotBlank() &&
            BuildConfig.RELAY_URL.isNotBlank()

    fun start(context: Context) {
        if (!isEnabled()) {
            return
        }
        if (!started.compareAndSet(false, true)) {
            // The flag says a loop is running, but a loop that has not made an attempt for this long
            // is gone: a coroutine that was cancelled or threw where nothing caught it leaves the flag
            // behind. Releasing it here is what makes a later call able to begin the loop again.
            val silentFor = System.currentTimeMillis() - lastAttemptAt
            if (lastAttemptAt != 0L && silentFor > STALE_LOOP_MS) {
                EventLogger.log("RELAY", "heartbeat was silent for " + (silentFor / 1000) + "s, restarting it")
                started.set(false)
                start(context)
            }
            return
        }

        val appContext = context.applicationContext

        EventLogger.log("RELAY", "heartbeat started")

        // Send a heartbeat right after any engine state change.
        scope.launch {
            RemoteControlManager.state.collect {
                wake.trySend(Unit)
            }
        }

        scope.launch {
            while (isActive) {
                try {
                    beat(appContext)
                    delay(MIN_GAP_MS)
                    withTimeoutOrNull(TICK_MS - MIN_GAP_MS) {
                        wake.receive()
                    }
                } catch (e: CancellationException) {
                    // This coroutine is the only thing that heartbeats. If it is cancelled the loop is
                    // gone, so the flag is released and the next start() can begin it again instead of
                    // finding it already "started" and doing nothing.
                    started.set(false)
                    throw e
                } catch (t: Throwable) {
                    // Nothing may leave this loop: a single uncaught throw here is a phone that never
                    // heartbeats again, which is exactly how one goes missing on the relay.
                    lastError = t.message ?: t.javaClass.simpleName
                    lastAttemptAt = System.currentTimeMillis()
                    Log.w(TAG, "heartbeat failed", t)
                    EventLogger.log(
                        "RELAY",
                        "heartbeat failed: " +
                            (t.message ?: t.javaClass.simpleName)
                    )
                    delay(MIN_GAP_MS)
                }
            }
        }
    }

    /** Random key that lets the console page read this phone's location from the relay. */
    fun locKey(context: Context): String {
        val prefs =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString("loc_key", null)
        if (!existing.isNullOrBlank()) {
            return existing
        }
        val created =
            UUID.randomUUID().toString().replace("-", "") +
                UUID.randomUUID().toString().replace("-", "").take(8)
        prefs.edit().putString("loc_key", created).apply()
        return created
    }

    private fun deviceId(context: Context): String = RelayCredentials.deviceId(context)

    private fun engineName(state: RemoteControlState): String =
        when (state) {
            is RemoteControlState.Ready -> "running"
            is RemoteControlState.Starting -> "starting"
            is RemoteControlState.Stopping -> "stopping"
            is RemoteControlState.Idle,
            is RemoteControlState.Error -> "stopped"
        }

    private suspend fun beat(context: Context) {
        // Pick up a changed quick-tunnel URL. When it changes, the state
        // update wakes the loop and an immediate heartbeat carries it.
        RemoteControlManager.refreshLivePublicUrl()

        val id = deviceId(context)
        val state = RemoteControlManager.state.value

        val body =
            JSONObject()
                .put("id", id)
                // The key is issued to this id, and the relay checks that a request comes from the
                // device it was issued to. Both fields carry the same value.
                .put("deviceId", id)
                .put("name", DeviceIdentity.getName())
                .put("version", BuildConfig.VERSION_NAME)
                .put("engine", engineName(state))
                .put("locKey", locKey(context))

        if (state is RemoteControlState.Ready) {
            body.put("localUrl", state.localUrl ?: JSONObject.NULL)
            body.put("publicUrl", state.publicUrl ?: JSONObject.NULL)
        } else {
            body.put("localUrl", JSONObject.NULL)
            body.put("publicUrl", JSONObject.NULL)
        }

        body.put(
            "diag",
            JSONObject()
                .put("extras", RemoteDiag.extras)
                .put("engine", RemoteDiag.engineCheck)
                .put("location", RemoteDiag.location)
        )

        LocationReporter.lastFix()?.let { fix ->
            body.put(
                "loc",
                JSONObject()
                    .put("lat", fix.lat)
                    .put("lon", fix.lon)
                    .put("acc", fix.acc)
                    .put("at", fix.at)
            )
        }

        val reply =
            post(context, "/api/device/heartbeat", body) ?: return

        val commands: JSONArray? = reply.optJSONArray("commands")
        if (commands != null) {
            for (i in 0 until commands.length()) {
                val c = commands.optJSONObject(i) ?: continue
                val commandId = c.optString("id")
                val type = c.optString("type")
                if (commandId.isBlank()) {
                    continue
                }
                val fresh =
                    synchronized(handled) {
                        if (handled.contains(commandId)) {
                            false
                        } else {
                            handled.add(commandId)
                            while (handled.size > MAX_HANDLED) {
                                handled.remove(handled.first())
                            }
                            true
                        }
                    }
                if (fresh) {
                    scope.launch {
                        runCommand(context, id, commandId, type)
                    }
                }
            }
        }

        // The owner's signed approval comes back the same way a command does: in the heartbeat reply.
        // This used to be unread - the reply was only ever looked at for commands and the function
        // returned before anything else - so on a build with no mail configuration an approval had no
        // way in at all. The verifier and the apply step are the same ones the other intakes use.
        reply.optJSONObject("approval")?.let { approval ->
            val text = ProtectionRemoval.approvalText(
                deviceId = approval.optString("deviceId"),
                requestId = approval.optString("requestId"),
                expiresAtSec = approval.optLong("expiresAt", 0L),
                signature = approval.optString("signature")
            )
            if (text.isNotBlank()) {
                scope.launch {
                    val verdict = ProtectionRemoval.consume(context, text)
                    EventLogger.log("RELAY", "approval -> " + verdict.name)
                }
            }
        }
    }

    private suspend fun runCommand(
        context: Context,
        id: String,
        commandId: String,
        type: String
    ) {
        EventLogger.log("RELAY", "command $type ($commandId)")

        var ok = false
        var note = ""

        try {
            when (type) {
                "START" -> {
                    val s = RemoteControlManager.state.value
                    if (s is RemoteControlState.Ready) {
                        ok = true
                        note = "already running"
                    } else {
                        if (s !is RemoteControlState.Starting) {
                            RemoteControlManager.start(
                                context,
                                RemoteControlManager.StartReason.USER_START
                            )
                        }
                        ok = waitFor(START_WAIT_MS) {
                            RemoteControlManager.state.value is RemoteControlState.Ready
                        }
                        note = if (ok) "started" else "not ready in time"
                    }
                }

                "STOP" -> {
                    val s = RemoteControlManager.state.value
                    if (s is RemoteControlState.Idle) {
                        ok = true
                        note = "already stopped"
                    } else {
                        RemoteControlManager.stop()
                        ok = waitFor(STOP_WAIT_MS) {
                            RemoteControlManager.state.value is RemoteControlState.Idle
                        }
                        note = if (ok) "stopped" else "not stopped in time"
                    }
                }

                else -> note = "unknown command"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            note = t.message ?: t.javaClass.simpleName
        }

        try {
            post(
                context,
                "/api/device/ack",
                JSONObject()
                    .put("id", id)
                    .put("deviceId", id)
                    .put("commandId", commandId)
                    .put("ok", ok)
                    .put("note", note.take(120))
            )
        } catch (t: Throwable) {
            Log.w(TAG, "ack failed", t)
        }

        wake.trySend(Unit)
    }

    private suspend fun waitFor(
        timeoutMs: Long,
        condition: () -> Boolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) {
                return true
            }
            delay(1_000L)
        }
        return condition()
    }

    private suspend fun post(
        context: Context,
        path: String,
        body: JSONObject
    ): JSONObject? {
        val first = postOnce(context, path, body)
        if (first.code != 401) return first.reply
        // A refused key is not a dead route: enroll once and send the same request again, so a
        // rotated key does not cost a beat or an acknowledgement.
        if (!RelayCredentials.hasOwnKey(context)) return null
        EventLogger.log("RELAY", "stored key refused on $path, enrolling again")
        if (!RelayCredentials.reenroll(context)) return null
        return postOnce(context, path, body).reply
    }

    private class PostResult(
        val code: Int,
        val reply: JSONObject?,
        val error: String = ""
    )

    private fun postOnce(
        context: Context,
        path: String,
        body: JSONObject
    ): PostResult {
        val base = BuildConfig.RELAY_URL.trimEnd('/')
        var conn: HttpURLConnection? = null
        var noted = false
        try {
            val opened = URL(base + path).openConnection() as HttpURLConnection
            conn = opened
            opened.requestMethod = "POST"
            opened.connectTimeout = HTTP_TIMEOUT_MS
            opened.readTimeout = HTTP_TIMEOUT_MS
            opened.doOutput = true
            opened.setRequestProperty("Content-Type", "application/json")
            opened.setRequestProperty(
                "Authorization",
                "Bearer " + RelayCredentials.current(context)
            )
            opened.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = opened.responseCode
            val text =
                (if (code in 200..299) opened.inputStream else opened.errorStream)
                    ?.bufferedReader()?.use { it.readText() }
                    ?: ""
            noteAttempt(context, path, code, if (code in 200..299) "" else text)
            noted = true
            if (code !in 200..299) {
                EventLogger.log("RELAY", "$path -> HTTP $code")
                return PostResult(code, null, text.take(200))
            }
            return PostResult(code, JSONObject(text))
        } catch (t: Throwable) {
            // No reply at all, or a reply that was not JSON. Either way it is an attempt that has to
            // appear in the report, with its own reason.
            if (!noted) {
                noteAttempt(context, path, 0, t.message ?: t.javaClass.simpleName)
            }
            throw t
        } finally {
            conn?.disconnect()
        }
    }
}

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

    /** One block for the diagnostics screen: whether the loop is running and what it last did. */
    fun diagnostics(): String {
        val age = if (lastAttemptAt == 0L) {
            "never"
        } else {
            ((System.currentTimeMillis() - lastAttemptAt) / 1000).toString() + "s ago"
        }
        return "heartbeat: enabled=" + isEnabled() +
            " loop=" + (if (started.get()) "running" else "not started") +
            " sent=" + beatsSent +
            " last attempt=" + age +
            " last code=" + (if (lastCode == 0) "none" else lastCode.toString()) +
            " last error=" + (if (lastError.isEmpty()) "none" else lastError)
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

        val commands: JSONArray =
            reply.optJSONArray("commands") ?: return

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

    private class PostResult(val code: Int, val reply: JSONObject?)

    private fun postOnce(
        context: Context,
        path: String,
        body: JSONObject
    ): PostResult {
        val base = BuildConfig.RELAY_URL.trimEnd('/')
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = HTTP_TIMEOUT_MS
            conn.readTimeout = HTTP_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty(
                "Authorization",
                "Bearer " + RelayCredentials.current(context)
            )
            conn.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val text =
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }
                    ?: ""
            lastAttemptAt = System.currentTimeMillis()
            lastCode = code
            lastError = if (code in 200..299) "" else text.take(160)
            if (code in 200..299) beatsSent++ else Unit
            if (code !in 200..299) {
                EventLogger.log("RELAY", "$path -> HTTP $code")
                return PostResult(code, null)
            }
            return PostResult(code, JSONObject(text))
        } finally {
            conn.disconnect()
        }
    }
}

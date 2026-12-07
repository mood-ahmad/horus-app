package neth.iecal.curbox.remotecontrol

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Everything this app tells the owner, carried over the relay.
 *
 * The release build ships no mail credentials, so the mail paths were silent there. The relay
 * already authenticates this device with the compiled device key for the heartbeat, and these use
 * the same key and the same host. Each message carries only the identifiers it needs; settings are
 * never sent.
 */
object RelayNotifier {

    private const val TAG = "RelayNotifier"
    private const val TIMEOUT_MS = 15_000

    const val PATH_ALERT = "/api/device/alert"
    const val PATH_READY = "/api/device/ready"
    const val PATH_LINKS = "/api/device/links"

    @Volatile
    private var appContext: Context? = null

    /** Called once at startup so the notifiers never need a Context threaded through them. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** What happened, in words a screen or a log can show. */
    sealed class Result {
        data object Sent : Result()

        /** [reason] says what actually went wrong, so nothing blames the connection blindly. */
        data class Failed(val reason: String) : Result()
    }

    fun isConfigured(): Boolean = try {
        BuildConfig.RELAY_DEVICE_KEY.isNotBlank() && BuildConfig.RELAY_URL.isNotBlank()
    } catch (_: Throwable) {
        false
    }

    /** Posts [body] to [path] with this device's compiled key. Never throws. */
    suspend fun post(path: String, body: JSONObject): Result = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.Failed("this build has no relay key")

        val base = BuildConfig.RELAY_URL.trimEnd('/')
        var conn: HttpURLConnection? = null
        try {
            conn = URL(base + path).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + BuildConfig.RELAY_DEVICE_KEY)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            EventLogger.log("RELAY", "$path -> HTTP $code")
            when {
                code in 200..299 -> Result.Sent
                code == 404 -> Result.Failed("the relay has no $path route yet (HTTP 404)")
                else -> Result.Failed("the relay refused it (HTTP $code)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "relay post failed: $path", t)
            EventLogger.log("RELAY", "$path failed: " + t.javaClass.simpleName)
            Result.Failed(t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Tells the owner the protection could not be restored. This is the one message whose whole
     * purpose is reaching him, so it is logged at every step.
     */
    suspend fun sendAlert(
        reason: String
    ): Boolean {
        val context = appContext
            ?: return fail(stage = "RELAY_ALERT", reason = "no application context yet")
        val body = JSONObject()
            .put("deviceId", ProtectionRemoval.deviceId(context))
            .put("deviceName", DeviceIdentity.getName())
            .put("kind", "service_down")
            .put("reason", reason)
            .put("at", System.currentTimeMillis())

        val result = post(PATH_ALERT, body)
        return when (result) {
            is Result.Sent -> {
                EventLogger.logStage(stage = "RELAY_ALERT", status = "OK")
                true
            }
            is Result.Failed -> fail(stage = "RELAY_ALERT", reason = result.reason)
        }
    }

    /**
     * Tells the owner remote control came up. The access URLs are deliberately not part of this
     * message; they go only when he asks for them.
     */
    suspend fun sendReadyStatus(
        networkType: String
    ): Boolean {
        val context = appContext
            ?: return fail(stage = "RELAY_READY", reason = "no application context yet")
        val body = JSONObject()
            .put("deviceId", ProtectionRemoval.deviceId(context))
            .put("deviceName", DeviceIdentity.getName())
            .put("kind", "ready")
            .put("networkType", networkType)
            .put("at", System.currentTimeMillis())

        return when (val result = post(PATH_READY, body)) {
            is Result.Sent -> {
                EventLogger.logStage(stage = "RELAY_READY", status = "OK")
                true
            }
            is Result.Failed -> fail(stage = "RELAY_READY", reason = result.reason)
        }
    }

    /**
     * Sends the access links the owner asked for: the local one, the public one, or both. Nothing is
     * posted when there is no link to send.
     */
    suspend fun sendLinks(
        localUrl: String?,
        publicUrl: String?,
        networkType: String
    ): Boolean {
        if (localUrl == null && publicUrl == null) {
            EventLogger.logStage(
                stage = "RELAY_LINKS",
                status = "SKIPPED",
                details = "reason=no_links"
            )
            return false
        }

        val context = appContext
            ?: return fail(stage = "RELAY_LINKS", reason = "no application context yet")
        val body = JSONObject()
            .put("deviceId", ProtectionRemoval.deviceId(context))
            .put("deviceName", DeviceIdentity.getName())
            .put("kind", "links")
            .put("networkType", networkType)
            .put("localUrl", localUrl ?: JSONObject.NULL)
            .put("publicUrl", publicUrl ?: JSONObject.NULL)
            .put("at", System.currentTimeMillis())

        return when (val result = post(PATH_LINKS, body)) {
            is Result.Sent -> {
                EventLogger.logStage(stage = "RELAY_LINKS", status = "OK")
                true
            }
            is Result.Failed -> fail(stage = "RELAY_LINKS", reason = result.reason)
        }
    }

    private fun fail(stage: String, reason: String): Boolean {
        EventLogger.logStage(stage = stage, status = "FAILED", details = reason)
        return false
    }
}

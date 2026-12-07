package neth.iecal.curbox.remotecontrol

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks the relay to carry a protection-removal request to the owner.
 *
 * The release build ships no mail credentials, so email cannot carry this. The relay already
 * authenticates this device with the compiled device key for the heartbeat, and this uses the same
 * key and the same host. Nothing but the two identifiers leaves the phone.
 */
object RemovalRequestRelay {

    private const val TAG = "RemovalRequestRelay"
    private const val PATH = "/api/device/removal-request"
    private const val TIMEOUT_MS = 15_000

    /** What happened, in words the screen can show. */
    sealed class Result {
        data object Sent : Result()

        /** [reason] says what actually went wrong, so the screen never blames the connection blindly. */
        data class Failed(val reason: String) : Result()
    }

    fun isConfigured(): Boolean = try {
        BuildConfig.RELAY_DEVICE_KEY.isNotBlank() && BuildConfig.RELAY_URL.isNotBlank()
    } catch (_: Throwable) {
        false
    }

    suspend fun send(deviceId: String, requestId: String): Result = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.Failed("this build has no relay key")

        val base = BuildConfig.RELAY_URL.trimEnd('/')
        var conn: HttpURLConnection? = null
        try {
            conn = URL(base + PATH).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + BuildConfig.RELAY_DEVICE_KEY)
            val body = JSONObject()
                .put("deviceId", deviceId)
                .put("requestId", requestId)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            EventLogger.log("RELAY", "$PATH -> HTTP $code")
            if (code in 200..299) {
                Result.Sent
            } else if (code == 404) {
                Result.Failed("the relay does not accept removal requests yet (HTTP 404)")
            } else {
                Result.Failed("the relay refused it (HTTP $code)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "removal request failed", t)
            EventLogger.log("RELAY", "$PATH failed: " + (t.javaClass.simpleName))
            Result.Failed(t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }
}

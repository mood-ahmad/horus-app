package neth.iecal.curbox.remotecontrol

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The relay key this install uses.
 *
 * The key compiled into the build is shared by every copy of the app, so anyone who unzips the APK
 * holds it. The relay can hand this install its own key instead: one enroll call, authenticated with
 * the compiled key, and every later call carries the per-install key. The compiled key stays the
 * fallback so a relay that cannot enroll yet, or a phone that has not reached it, behaves exactly as
 * it does today.
 *
 * The stored key lives in this app's private preferences: it survives an app update and is gone on a
 * data clear, which is the lifetime a device credential should have. It is never written to the event
 * log, never shown, and never sent anywhere except the relay it belongs to.
 */
object RelayCredentials {

    private const val PREFS = "relay_credentials"
    private const val KEY_STORED = "device_key"
    private const val PATH_ENROLL = "/api/device/enroll"
    private const val TIMEOUT_MS = 15_000

    @Volatile
    private var cached: String? = null

    @Volatile
    private var loaded = false

    /** The compiled key, which every install of this build shares. */
    fun compiledKey(): String = try {
        BuildConfig.RELAY_DEVICE_KEY
    } catch (_: Throwable) {
        ""
    }

    /** This install's own key, or null when it has not enrolled yet. */
    fun stored(context: Context): String? {
        if (loaded) return cached
        val value = try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STORED, null)
        } catch (_: Throwable) {
            null
        }
        cached = value
        loaded = true
        return value
    }

    /** What every relay call should send: the per-install key when there is one, else the compiled key. */
    fun current(context: Context): String = stored(context) ?: compiledKey()

    /** True when this install already has its own key. */
    fun hasOwnKey(context: Context): Boolean = !stored(context).isNullOrEmpty()

    /** Forgets this install's key, so the next call falls back to the compiled one. */
    fun clear(context: Context) {
        cached = null
        loaded = true
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_STORED)
                .apply()
        } catch (_: Throwable) {
        }
        EventLogger.log("RELAY", "device key cleared")
    }

    private fun save(context: Context, key: String) {
        cached = key
        loaded = true
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STORED, key)
                .apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * Enrolls this install if it has no key of its own yet. Never throws, never blocks anything: a
     * failure just means the compiled key keeps being used.
     */
    suspend fun enrollIfNeeded(context: Context): Boolean {
        if (hasOwnKey(context)) return true
        return enroll(context)
    }

    /** Drops the stored key and enrolls again, for when the relay refuses it. */
    suspend fun reenroll(context: Context): Boolean {
        clear(context)
        return enroll(context)
    }

    private suspend fun enroll(context: Context): Boolean = withContext(Dispatchers.IO) {
        val base = try {
            BuildConfig.RELAY_URL.trimEnd('/')
        } catch (_: Throwable) {
            ""
        }
        val bearer = compiledKey()
        if (base.isEmpty() || bearer.isEmpty()) {
            EventLogger.log("RELAY", "enroll skipped: no relay url or compiled key")
            return@withContext false
        }

        var conn: HttpURLConnection? = null
        try {
            conn = URL(base + PATH_ENROLL).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + bearer)
            val body = JSONObject().put("deviceId", ProtectionRemoval.deviceId(context))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                EventLogger.log("RELAY", PATH_ENROLL + " -> HTTP " + code)
                return@withContext false
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val key = try {
                JSONObject(text).optString("key", "")
            } catch (_: Throwable) {
                ""
            }
            if (key.isEmpty()) {
                EventLogger.log("RELAY", "enroll returned no key")
                return@withContext false
            }
            save(context, key)
            EventLogger.log("RELAY", "enrolled this install, using its own key from now on")
            true
        } catch (t: Throwable) {
            EventLogger.log("RELAY", "enroll failed: " + t.javaClass.simpleName)
            false
        } finally {
            conn?.disconnect()
        }
    }
}

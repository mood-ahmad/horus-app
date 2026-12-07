package neth.iecal.curbox.remotecontrol

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * The relay key this install uses, and the device id it is issued to.
 *
 * The key compiled into the build is shared by every copy of the app, so anyone who unzips the APK
 * holds it. The relay hands this install its own key instead: one enroll call, authenticated with
 * the compiled key, and every later call carries the per-install key. The compiled key stays the
 * fallback so a relay that cannot enroll yet, or a phone that has not reached it, behaves exactly as
 * it does today.
 *
 * The stored key lives in this app's private preferences: it survives an app update and is gone on a
 * data clear, which is the lifetime a device credential should have. It is never written to the event
 * log, never shown, and never sent anywhere except the relay it belongs to.
 *
 * The key is bound to one device id, and the relay checks that the id in a request body is the id the
 * key was issued to. [deviceId] is therefore the single id every route uses, not just the one enroll
 * sends: it is the id the relay already knows this phone by, derived from the Android ID so it
 * survives a reinstall, and kept in the same preferences the heartbeat has always used.
 */
object RelayCredentials {

    private const val PREFS = "relay_credentials"
    private const val KEY_STORED = "device_key"
    private const val KEY_ENROLL_BLOCKED_UNTIL = "enroll_blocked_until"
    private const val PATH_ENROLL = "/api/device/enroll"
    private const val TIMEOUT_MS = 15_000

    /**
     * Where the key lives now: a file, not preferences.
     *
     * The accessibility service runs in its own process, and Android gives each process its own copy
     * of a preferences file, loaded once and never refreshed when the other process writes it. A key
     * enrolled in one process was invisible in the other, so both enrolled, each enroll re-issued a
     * key, and each process then held a key the other had already replaced. The relay answered 401.
     * A file is read fresh on every call, so both processes see the same key.
     */
    private const val KEY_FILE = "device_key.txt"
    private const val ID_FILE = "device_id.txt"
    private const val BLOCKED_FILE = "enroll_blocked_until.txt"
    private const val LOCK_FILE = "enroll.lock"

    /** The heartbeat's own storage, so an install keeps the id the relay already knows it by. */
    private const val DEVICE_PREFS = "horus_relay"
    private const val KEY_DEVICE_ID = "device_id"

    /** After a plain network failure, wait this long before asking the relay again. */
    private const val RETRY_AFTER_FAILURE_MS = 60_000L

    /** A device waiting for the owner to approve it should not ask on every launch. */
    private const val RETRY_WHILE_PENDING_MS = 5 * 60_000L

    /**
     * A closed enrollment is retried slowly rather than never: a device that stops asking because it
     * was told no once stays lost until the app is opened, and the relay can open enrollment again at
     * any time.
     */
    private const val RETRY_WHEN_CLOSED_MS = 15 * 60_000L

    private fun relayDir(context: Context): File =
        File(context.applicationContext.filesDir, "relay")

    private fun keyFile(context: Context): File = File(relayDir(context), KEY_FILE)

    private fun readText(file: File): String? = try {
        if (file.isFile) file.readText().trim().takeIf { it.isNotEmpty() } else null
    } catch (_: Throwable) {
        null
    }

    /** Written through a temporary file, so a reader never sees half a key. */
    private fun writeText(file: File, text: String) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Runs [block] with an exclusive lock held across processes, so two processes cannot enroll at
     * the same time and replace each other's key. If the lock cannot be taken the block still runs:
     * a relay call that fails is better than a button that does nothing.
     */
    private fun <T> withEnrollLock(context: Context, block: () -> T): T = try {
        val file = File(relayDir(context), LOCK_FILE)
        file.parentFile?.mkdirs()
        FileChannel.open(file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { block() }
        }
    } catch (_: Throwable) {
        block()
    }

    /** The compiled key, which every install of this build shares. */
    fun compiledKey(): String = try {
        BuildConfig.RELAY_DEVICE_KEY
    } catch (_: Throwable) {
        ""
    }

    /**
     * The id this phone is known by on the relay, and the id its key is issued to. Derived from the
     * Android ID so a reinstall keeps the same device rather than registering a new one.
     */
    fun deviceId(context: Context): String {
        val idFile = File(relayDir(context), ID_FILE)
        readText(idFile)?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let {
            writeText(idFile, it)
            return it
        }
        val androidId = try {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            )
        } catch (_: Throwable) {
            null
        }
        val created = if (!androidId.isNullOrBlank()) {
            UUID.nameUUIDFromBytes(("horus-device:" + androidId).toByteArray(Charsets.UTF_8)).toString()
        } else {
            UUID.randomUUID().toString()
        }
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        writeText(idFile, created)
        return created
    }

    /**
     * This install's own key, or null when it has not enrolled yet.
     *
     * Read from the file every time: a cached value in one process goes stale the moment the other
     * process enrolls, and that is exactly what made the report fail while enrollment succeeded.
     */
    fun stored(context: Context): String? {
        val fromFile = readText(keyFile(context))
        if (fromFile != null) return fromFile
        // A key saved by a build that still used preferences, carried over once.
        val legacy = try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STORED, null)
        } catch (_: Throwable) {
            null
        }
        if (!legacy.isNullOrBlank()) {
            writeText(keyFile(context), legacy)
            return legacy
        }
        return null
    }

    /** What every relay call should send: the per-install key when there is one, else the compiled key. */
    fun current(context: Context): String = stored(context) ?: compiledKey()

    /** True when this install already has its own key. */
    fun hasOwnKey(context: Context): Boolean = !stored(context).isNullOrEmpty()

    /** Forgets this install's key, so the next call falls back to the compiled one. */
    fun clear(context: Context) {
        try {
            keyFile(context).delete()
        } catch (_: Throwable) {
        }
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
        writeText(keyFile(context), key)
        // Kept as a mirror only, for a build that reads preferences.
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STORED, key)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun blockedUntil(context: Context): Long =
        readText(File(relayDir(context), BLOCKED_FILE))?.toLongOrNull() ?: 0L

    private fun blockFor(context: Context, millis: Long) {
        writeText(File(relayDir(context), BLOCKED_FILE), (System.currentTimeMillis() + millis).toString())
    }

    /**
     * Enrolls this install if it has no key of its own yet. Never throws, never blocks anything: a
     * failure just means the compiled key keeps being used.
     */
    suspend fun enrollIfNeeded(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (hasOwnKey(context)) return@withContext true
        if (System.currentTimeMillis() < blockedUntil(context)) return@withContext false
        withEnrollLock(context) {
            // Another process may have enrolled while this one waited for the lock. Enrolling again
            // would replace the key it just stored.
            if (hasOwnKey(context)) true else enrollLocked(context)
        }
    }

    /** Drops the stored key and enrolls again, for when the relay refuses it. */
    suspend fun reenroll(context: Context): Boolean = withContext(Dispatchers.IO) {
        withEnrollLock(context) {
            clear(context)
            enrollLocked(context)
        }
    }

    private fun enrollLocked(context: Context): Boolean {
        val base = try {
            BuildConfig.RELAY_URL.trimEnd('/')
        } catch (_: Throwable) {
            ""
        }
        val bearer = compiledKey()
        if (base.isEmpty() || bearer.isEmpty()) {
            EventLogger.log("RELAY", "enroll skipped: no relay url or compiled key")
            return false
        }

        val id = deviceId(context)
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(base + PATH_ENROLL).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + bearer)
            conn.outputStream.use {
                it.write(JSONObject().put("deviceId", id).toString().toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val text = try {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Throwable) {
                    ""
                }
                val reason = try {
                    JSONObject(text).optString("error", "")
                } catch (_: Throwable) {
                    ""
                }
                when {
                    code == 403 && reason.contains("closed", ignoreCase = true) -> {
                        blockFor(context, RETRY_WHEN_CLOSED_MS)
                        EventLogger.log("RELAY", "enroll closed by the relay: " + reason)
                    }
                    // Pending owner approval: the device exists, the owner has not allowed it yet.
                    code == 403 -> {
                        blockFor(context, RETRY_WHILE_PENDING_MS)
                        EventLogger.log("RELAY", "enroll waiting for the owner: " + reason)
                    }
                    code == 429 -> {
                        val waitSec = try {
                            JSONObject(text).optInt("retryAfterSec", 60)
                        } catch (_: Throwable) {
                            60
                        }
                        blockFor(context, waitSec.coerceIn(5, 86_400) * 1000L)
                        EventLogger.log("RELAY", "enroll rate limited, retry after " + waitSec + "s")
                    }
                    code == 401 -> {
                        blockFor(context, RETRY_AFTER_FAILURE_MS)
                        EventLogger.log("RELAY", PATH_ENROLL + " -> HTTP 401")
                    }
                    else -> {
                        blockFor(context, RETRY_AFTER_FAILURE_MS)
                        EventLogger.log("RELAY", PATH_ENROLL + " -> HTTP " + code)
                    }
                }
                return false
            }

            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val reply = try {
                JSONObject(text)
            } catch (_: Throwable) {
                JSONObject()
            }
            val key = reply.optString("key", "")
            if (key.isEmpty()) {
                blockFor(context, RETRY_AFTER_FAILURE_MS)
                EventLogger.log("RELAY", "enroll returned no key")
                return false
            }
            // The key belongs to the id that was asked for. A different id in the reply would mean
            // the relay answered about another device, and that key must not be stored.
            val answeredFor = reply.optString("deviceId", "")
            if (answeredFor.isNotEmpty() && answeredFor != id) {
                blockFor(context, RETRY_AFTER_FAILURE_MS)
                EventLogger.log("RELAY", "enroll answered for another device id, not stored")
                return false
            }
            save(context, key)
            EventLogger.log(
                "RELAY",
                if (reply.optBoolean("issued", true)) {
                    "enrolled this install, using its own key from now on"
                } else {
                    "enroll returned this install's existing key"
                }
            )
            true
        } catch (t: Throwable) {
            blockFor(context, RETRY_AFTER_FAILURE_MS)
            EventLogger.log("RELAY", "enroll failed: " + t.javaClass.simpleName)
            false
        } finally {
            conn?.disconnect()
        }
    }
}

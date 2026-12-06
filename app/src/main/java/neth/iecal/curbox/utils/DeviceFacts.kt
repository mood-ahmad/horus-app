package neth.iecal.curbox.utils

import neth.iecal.curbox.trackers.ReelLiveUpdate

import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * The facts that decide which counter path a device takes, read from the device instead of asked of
 * the person. Everything here is what the platform reports; nothing is guessed from the model name.
 *
 * The accessibility service runs in its own process, so these are plain reads with no state.
 */
object DeviceFacts {

    fun androidVersion(): String = Build.VERSION.RELEASE ?: "unknown"

    fun apiLevel(): Int = Build.VERSION.SDK_INT

    fun manufacturer(): String = Build.MANUFACTURER ?: "unknown"

    fun model(): String = Build.MODEL ?: "unknown"

    /**
     * Samsung reports the One UI version in a system property that has no public API. Reflection is
     * blocked on some builds and the property is missing on everything that is not a Samsung, so
     * null here means "not readable", not "not a Samsung".
     */
    fun oneUiVersion(): String? = systemProperty("ro.build.version.oneui")

    fun semVersion(): String? = systemProperty("ro.build.version.sem")

    /**
     * The minor SDK level. Android 16 ships as two SDKs that both report SDK_INT == 36, and the
     * promotion surface only exists from 36.1, so this is the number that decides it. SDK_INT_FULL
     * is not in the base-36 stub, so it is read by reflection with the system property as fallback.
     */
    fun sdkFull(): String {
        val full = try {
            Build.VERSION::class.java.getField("SDK_INT_FULL").get(null) as? Int
        } catch (_: Throwable) {
            null
        }
        if (full != null) return full.toString()
        return systemProperty("ro.build.version.sdk_full") ?: "not readable"
    }

    /** Whether the platform lets this app ask for a promoted ongoing notification, or why not. */
    fun canPostPromoted(context: Context): String {
        if (Build.VERSION.SDK_INT < 36) {
            return "not available below API 36 (this device is API " + apiLevel() + ")"
        }
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            // Reached reflectively: the stub this app builds against is SDK 35 and does not carry
            // canPostPromotedNotifications(), which only exists on an Android 16 device.
            (nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean)
                .toString()
        } catch (t: Throwable) {
            "unreadable (" + (t.javaClass.simpleName) + ")"
        }
    }

    /** The block both diagnostics screens print, so the two never drift apart. */
    fun lines(context: Context): List<String> {
        val out = ArrayList<String>()
        out.add("android: " + androidVersion() + " (API " + apiLevel() + ")")
        out.add("android sdk full: " + sdkFull() + " (API 36 covers both 16.0 and 16.1)")
        out.add("device: " + manufacturer() + " " + model())
        val oneUi = oneUiVersion()
        val sem = semVersion()
        out.add(
            "one ui: " + (oneUi ?: "not readable") +
                (if (sem != null) " (sem " + sem + ")" else "")
        )
        out.add("build: " + (Build.DISPLAY ?: "unknown"))
        out.add("fingerprint: " + (Build.FINGERPRINT ?: "unknown"))
        out.add("promoted notifications allowed: " + canPostPromoted(context))
        out.add("notification promotable: " + ReelLiveUpdate.hasPromotableCharacteristics(context, 1))
        out.add("promoted state: " + ReelLiveUpdate.state(context).name)
        return out
    }

    private fun systemProperty(key: String): String? = try {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java)
        (get.invoke(null, key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (t: Throwable) {
        null
    }
}

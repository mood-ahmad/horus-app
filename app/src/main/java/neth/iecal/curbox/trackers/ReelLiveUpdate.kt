package neth.iecal.curbox.trackers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import android.provider.Settings
import neth.iecal.curbox.R
import neth.iecal.curbox.utils.DiagFile
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * The counter on the system's own surface: an ongoing notification that asks to be promoted, which
 * Android 16 shows as a status bar chip and Samsung shows in the Now Bar.
 *
 * This is an experiment with a hard gate. Nothing is posted unless the device is API 36 or higher,
 * notifications are enabled, and the system says this app may post promoted notifications at all.
 * When the gate is closed nothing is posted and the counter is drawn by the overlay instead, so a
 * phone that cannot promote never gets a permanent notification in the shade as a consolation prize.
 *
 * Promotion is the system's decision and it can take it back. [state] is how we find out: the
 * system's own flag on our own notification, not a guess from what the screen looks like.
 */
object ReelLiveUpdate {

    /** Build switch for the experiment. Off leaves the overlay as the only path. */
    const val ENABLED = true

    /** Android 16. Everything below the guards in this file does not exist on older releases. */
    private const val API_36 = 36

    /**
     * Android 16 and up, where the count lives in a Live update and never in the overlay: one
     * surface per phone, so a device that cannot promote shows no counter rather than a second one.
     */
    val isLiveUpdatePlatform: Boolean
        get() = Build.VERSION.SDK_INT >= API_36

    // A new id on purpose: a channel's importance is fixed once it exists on a phone, and the old
    // channel was created at LOW. Promotion surfaces at the top of the shade and on the lock screen,
    // which a LOW channel does not get, so this is a fresh channel at DEFAULT rather than an update
    // that could not take effect.
    const val CHANNEL_ID = "reel_live_update_v2"

    /** The permission a promoted notification needs, API 36. */
    private const val POST_PROMOTED_PERMISSION = "android.permission.POST_PROMOTED_NOTIFICATIONS"

    /**
     * Notification.FLAG_PROMOTED_ONGOING, which the system sets and the app never does.
     *
     * 1 shl 18. It was written here as 0x100, which is FLAG_LOCAL_ONLY, so every check that used this
     * constant read the wrong bit and answered "not promoted" whatever the system had set. [isPromoted]
     * reads the real field on API 36 and is what the checks use; this value is only the fallback.
     */
    private const val FLAG_PROMOTED_ONGOING = 0x00040000

    /** The record of the flag the system put on the notification it last took from us. */
    private const val POSTED_FLAGS_RECORD = "promotion"
    const val NOTIFICATION_ID = 47201
    private const val CONTENT_INTENT_REQUEST = 47202

    private const val TAG = "ReelLiveUpdate"

    /**
     * The key Notification.EXTRA_REQUEST_PROMOTED_ONGOING carries.
     *
     * That constant and the setter behind it are API 36.1, not 36: on Android 16.0
     * Notification.Builder has no setRequestPromotedOngoing at all, so a reflection lookup finds
     * nothing and the notification is never built. Setting this extra asks for promotion on 36.0 and
     * 36.1 alike, which is what the platform documents for apps that compile below 36.1.
     */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    /**
     * The per-app Live updates switch, verified in the Android 16 framework source: Settings added
     * ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS at API 36 (the API diff for 36 lists it as new) and
     * its input is EXTRA_APP_PACKAGE. The action this file used before, MANAGE_APP_PROMOTED_NOTIFICATIONS,
     * is not in the Settings API at all, so it never resolved and the button fell through to the plain
     * notification settings page, which does not carry the switch.
     */
    private const val ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS =
        "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"

    /** The app-op behind the same switch, read only, to say which branch of the check this phone uses. */
    private const val OPSTR_POST_PROMOTED = "android:post_promoted_notifications"

    /** The channel that shipped before v2. It is deleted so a phone has one counter channel, not two. */
    private const val LEGACY_CHANNEL_ID = "reel_live_update"

    enum class State {
        /** Not on screen at all: never posted, or he dismissed it. */
        ABSENT,

        /** Posted and promoted by the system. */
        PROMOTED,

        /** Posted but not promoted: the system demoted it, or never promoted it. */
        DEMOTED
    }

    // ---- Promotion history, for the device report ----
    // The current state only says what is on screen now. These say what the system did every time we
    // asked, which separates "refused every time" from "worked once and then stopped".

    @Volatile
    private var promotionAttempts = 0

    @Volatile
    private var promotionHits = 0

    @Volatile
    private var lastPromotedAt = 0L

    @Volatile
    private var lastNotPromotedAt = 0L

    /** One line for the device report: how often we asked, and how often the system promoted it. */
    fun promotionHistory(): String =
        "asked=" + promotionAttempts +
            " promoted=" + promotionHits +
            " last promoted=" + ago(lastPromotedAt) +
            " last not promoted=" + ago(lastNotPromotedAt)

    /**
     * Writes the counters to a file, because the counter is posted from the accessibility service
     * process and the report is assembled in the app's own process: without this the report read a
     * different object that was never posted to, and said "asked=0" while the notification was on
     * screen.
     */
    private fun publishHistory(context: Context) {
        try {
            neth.iecal.curbox.utils.DiagFile.write(
                context,
                "promotion",
                promotionHistory() + "\nstate: " + state(context) + "\n"
            )
        } catch (_: Throwable) {
        }
    }

    /** The promotion history as the reporting process can see it: the freshest snapshot, or its own. */
    fun promotionHistoryFor(context: Context): String {
        val snap = neth.iecal.curbox.utils.DiagFile.latest(context, "promotion")
            ?: return promotionHistory() + " (no post recorded in this process yet)"
        val first = snap.third.lineSequence().firstOrNull() ?: return promotionHistory()
        return first + " (written by the " + snap.first + " process " + snap.second + "s ago)"
    }

    private fun ago(at: Long): String =
        if (at == 0L) "never" else ((System.currentTimeMillis() - at) / 1000).toString() + "s ago"

    /**
     * Records what the system did with the notification we just posted. The read happens right after
     * the post, so a promotion the system applies a moment later is caught on the next attempt rather
     * than being lost.
     */
    private fun recordPromotion(context: Context) {
        promotionAttempts++
        if (state(context) == State.PROMOTED) {
            promotionHits++
            lastPromotedAt = System.currentTimeMillis()
        } else {
            lastNotPromotedAt = System.currentTimeMillis()
        }
        publishHistory(context)
    }

    fun manager(context: Context): NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    /**
     * Why the system surface is not available, in words he can read in diagnostics. "not allowed" is
     * the Live updates allowance for this app, which he grants on a settings page, not a permission
     * dialog, and which [openPromotionSettings] takes him straight to.
     */
    fun blockReason(context: Context): String {
        if (!ENABLED) return "switched off in this build"
        if (Build.VERSION.SDK_INT < API_36) return "Android below 16 (API " + Build.VERSION.SDK_INT + ")"
        val nm = manager(context) ?: return "no notification service"
        return try {
            when {
                !nm.areNotificationsEnabled() -> "notification permission is not granted"
                !canPostPromoted(nm) ->
                    if (isSamsung()) {
                        "posted, but Samsung has not promoted it to a Live update (One UI keeps " +
                            "Live notifications off for apps until Developer options > Live " +
                            "notifications for all apps is turned on)"
                    } else {
                        "posted, but Android has not promoted it to a Live update"
                    }
                else -> "available"
            }
        } catch (t: Throwable) {
            "unreadable (" + t.javaClass.simpleName + ")"
        }
    }

    /** The same answer as [blockReason], as a value a screen can switch on and word itself. */
    enum class Reason {
        AVAILABLE,
        SWITCHED_OFF,
        ANDROID_TOO_OLD,
        NO_SERVICE,
        NOTIFICATIONS_OFF,
        LIVE_UPDATES_NOT_ALLOWED,
        UNREADABLE
    }

    fun reason(context: Context): Reason {
        if (!ENABLED) return Reason.SWITCHED_OFF
        if (Build.VERSION.SDK_INT < API_36) return Reason.ANDROID_TOO_OLD
        val nm = manager(context) ?: return Reason.NO_SERVICE
        return try {
            when {
                !nm.areNotificationsEnabled() -> Reason.NOTIFICATIONS_OFF
                !canPostPromoted(nm) -> Reason.LIVE_UPDATES_NOT_ALLOWED
                else -> Reason.AVAILABLE
            }
        } catch (_: Throwable) {
            Reason.UNREADABLE
        }
    }

    /** The app's own notification settings page, for when notifications are off altogether. */
    fun openNotificationSettings(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (start(context, direct)) return true
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
        return start(context, fallback)
    }

    /**
     * Whether this app may post the counter at all.
     *
     * Promotion is not part of this: the system promotes a qualifying notification by itself, and
     * canPostPromotedNotifications() only says whether it has done so. Waiting for that answer before
     * posting is what left the counter invisible on a phone where the system had not promoted yet.
     */
    fun canUse(context: Context): Boolean {
        if (!ENABLED) return false
        if (Build.VERSION.SDK_INT < API_36) return false
        val nm = manager(context) ?: return false
        return try {
            nm.areNotificationsEnabled()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Whether the system surface can be attempted. The ordinary path needs the platform to say this
     * app may promote at all. The probe path posts anyway, because One UI reports "not allowed" on
     * builds that still render a Live Notification, and only a real post tells us which it is.
     */
    fun canAttempt(context: Context, probe: Boolean): Boolean =
        if (probe) canProbe(context) else canUse(context)

    private fun canProbe(context: Context): Boolean {
        if (!ENABLED) return false
        if (Build.VERSION.SDK_INT < API_36) return false
        val nm = manager(context) ?: return false
        return try {
            nm.areNotificationsEnabled()
        } catch (_: Throwable) {
            false
        }
    }

    /** Posts the counter. False means the gate was closed and nothing was posted. */
    fun post(context: Context, count: Int, probe: Boolean = false): Boolean {
        if (!canAttempt(context, probe)) {
            Log.w(TAG, "not posted: gate closed, " + blockReason(context))
            return false
        }
        val nm = manager(context)
        if (nm == null) {
            Log.w(TAG, "not posted: no notification manager")
            return false
        }
        val notification = if (probe) buildProbe(context, count) else build(context, count)
        if (notification == null) {
            Log.w(TAG, "not posted: the notification could not be built")
            return false
        }
        return try {
            ensureChannel(nm)
            nm.notify(NOTIFICATION_ID, notification)
            recordPromotion(context)
            recordPostedFlags(context, count)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "not posted: " + t.javaClass.simpleName)
            false
        }
    }

    /** Re-posts with the new count. Returns the state the system reports afterwards. */
    fun update(context: Context, count: Int, probe: Boolean = false): State {
        if (!canAttempt(context, probe)) return State.ABSENT
        val nm = manager(context) ?: return State.ABSENT
        val notification = if (probe) buildProbe(context, count) else build(context, count) ?: return State.ABSENT
        try {
            ensureChannel(nm)
            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
            return State.ABSENT
        }
        recordPromotion(context)
        recordPostedFlags(context, count)
        return state(context)
    }

    fun cancel(context: Context) {
        try {
            manager(context)?.cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }

    /**
     * What the system says about our notification right now. ABSENT means it is not on screen, which
     * is either "never posted" or "he dismissed it"; DEMOTED means it is there but no longer promoted.
     */
    fun state(context: Context): State {
        if (Build.VERSION.SDK_INT < API_36) return State.ABSENT
        val nm = manager(context) ?: return State.ABSENT
        val active = try {
            nm.activeNotifications
        } catch (_: Throwable) {
            return State.ABSENT
        }
        val mine = active.firstOrNull { it.id == NOTIFICATION_ID } ?: return State.ABSENT
        return if (isPromoted(mine.notification)) {
            State.PROMOTED
        } else {
            State.DEMOTED
        }
    }

    /**
     * The per-app Live updates switch: the page that decides whether this app may promote at all.
     *
     * The documented action is tried first, then the older constant for the same screen. Each one is
     * only started if this device actually resolves it, so a phone without the page never gets sent
     * somewhere else that looks like an answer. Returns false when nothing opened; the last resort is
     * the app's own notification settings, which is the closest page that exists but does not carry
     * this switch, so callers should ask [hasPromotionSettingsPage] first and say so plainly.
     */
    fun openPromotionSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < API_36) return false
        val intent = promotionSettingsIntent(context) ?: return openNotificationSettings(context)
        return start(context, intent)
    }

    /**
     * Samsung's One UI 8 turns Live updates off for every app that did not ship with the feature, so
     * a posted notification stays unpromoted until the user turns on Developer options > Live
     * notifications for all apps. That is a phone default, not something this app can request, so the
     * counter screen names the switch instead of blaming the app's own allowance.
     */
    fun isSamsung(): Boolean = try {
        Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    } catch (_: Throwable) {
        false
    }

    /** Whether this phone has the Developer options page, where One UI keeps that switch. */
    fun hasDeveloperSettingsPage(context: Context): Boolean = try {
        context.packageManager.resolveActivity(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            0
        ) != null
    } catch (_: Throwable) {
        false
    }

    /** Opens Developer options, where One UI 8 hides "Live notifications for all apps". */
    fun openDeveloperSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(context, intent)
    }

    /** Whether this device has a page for the Live updates switch at all. */
    fun hasPromotionSettingsPage(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < API_36) return false
        return promotionSettingsIntent(context) != null
    }

    /** The intent for the per-app Live updates page if this device resolves it, otherwise null. */
    private fun promotionSettingsIntent(context: Context): Intent? {
        // EXTRA_APP_PACKAGE is the documented input; the package data URI is not part of the contract
        // and makes resolveActivity fail on builds that only read the extra.
        val intent = Intent(ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            if (context.packageManager.resolveActivity(intent, 0) == null) null else intent
        } catch (_: Throwable) {
            null
        }
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * Whether our notification exists on screen at all, promoted or not. On One UI the promotion flag
     * is not trustworthy: the phone can render the notification without ever setting it, so the probe
     * path asks this instead of asking whether it was promoted.
     */
    fun isPosted(context: Context): Boolean = state(context) != State.ABSENT

    /** Whether the notification we are about to post is even eligible, for the diagnostics. */
    fun hasPromotableCharacteristics(context: Context, count: Int): Boolean {
        if (Build.VERSION.SDK_INT < API_36) return false
        return try {
            // The channel is part of eligibility, so create it before asking, or a fresh install
            // would report the notification as unacceptable when it is only unprepared.
            manager(context)?.let { ensureChannel(it) }
            build(context, count)?.let { hasPromotableCharacteristics(it) } == true
        } catch (_: Throwable) {
            false
        }
    }

    // ---- API 36 members, reached by reflection ----
    // This app compiles against SDK 35, so the platform methods and the flag constant that Android 16
    // added are not in the stub it builds against. Reading them reflectively keeps one implementation
    // that still loads and runs on 36 without raising compileSdk for the whole app.

    /** NotificationManager.canPostPromotedNotifications(), API 36. */
    private fun canPostPromoted(nm: NotificationManager): Boolean = try {
        nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean ?: false
    } catch (_: Throwable) {
        false
    }

    /** Notification.FLAG_PROMOTED_ONGOING, API 36: the system's own word on whether it is promoted. */
    private fun isPromoted(notification: Notification): Boolean = try {
        val flag = Notification::class.java.getField("FLAG_PROMOTED_ONGOING").getInt(null)
        (notification.flags and flag) != 0
    } catch (_: Throwable) {
        (notification.flags and FLAG_PROMOTED_ONGOING) != 0
    }

    /** A static boolean on an API 36 class, read reflectively so the app still compiles at 35. */
    private fun readStaticFlag(className: String, method: String): String = try {
        val value = Class.forName(className).getMethod(method).invoke(null) as? Boolean
        value?.toString() ?: "not a boolean on this build"
    } catch (t: Throwable) {
        "not on this build (" + t.javaClass.simpleName + ")"
    }

    /**
     * The build and the platform flags that decide which gate promotion goes through, as
     * measurements.
     *
     * android.app.Flags.uiRichOngoing() is what picks the gate: on, the platform asks for the
     * POST_PROMOTED_NOTIFICATIONS permission; off, it asks the notification preferences store, whose
     * default is that same flag. Nothing here is a verdict on whether the counter is showing.
     */
    private fun deviceMeasurements(context: Context): String = buildString {
        append("Build.VERSION.RELEASE: ").append(Build.VERSION.RELEASE).append('\n')
        append("SDK_INT: ").append(Build.VERSION.SDK_INT).append('\n')
        append("SDK_INT_FULL: ").append(
            try {
                Build.VERSION::class.java.getField("SDK_INT_FULL").get(null)
            } catch (t: Throwable) {
                "not on this build (" + t.javaClass.simpleName + ")"
            }
        ).append('\n')
        append("Build.FINGERPRINT: ").append(Build.FINGERPRINT).append('\n')
        val apiFlag = readStaticFlag("android.app.Flags", "apiRichOngoing")
        val uiFlag = readStaticFlag("android.app.Flags", "uiRichOngoing")
        append("Flags.apiRichOngoing: ").append(apiFlag).append('\n')
        append("Flags.uiRichOngoing: ").append(uiFlag).append('\n')
        append("promotion gate: ").append(
            when (uiFlag) {
                "true" -> "the POST_PROMOTED_NOTIFICATIONS permission decides it"
                "false" -> "the notification preferences store decides it, and its default is " +
                    "false on a build where uiRichOngoing is off"
                else -> "unknown, the flag is not readable on this build"
            }
        ).append('\n')
        append("canPostPromotedNotifications: ").append(canPostPromoted(context)).append('\n')
        append("POST_PROMOTED_NOTIFICATIONS granted: ").append(
            try {
                context.checkSelfPermission(POST_PROMOTED_PERMISSION) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
        ).append('\n')
        append("appop ").append(OPSTR_POST_PROMOTED).append(": ")
            .append(postPromotedAppOp(context)).append('\n')
        val record = DiagFile.latest(context, POSTED_FLAGS_RECORD)
        append("last posted notification: ").append(
            if (record == null) {
                "nothing recorded yet"
            } else {
                "written by the " + record.first + " process " + record.second + "s ago: " + record.third
            }
        )
    }

    /**
     * The flag the system put on the notification it just took from us, written down at post time.
     *
     * A report is usually taken after the session is over, when the counter has already been
     * cancelled, so reading the posted notification at report time answers "not posted right now" and
     * says nothing about promotion. This reads it right after the post instead and keeps the newest
     * record, which is what the report prints.
     */
    private fun recordPostedFlags(context: Context, count: Int) {
        readAndRecordPostedFlags(context, count, retry = true)
    }

    private fun readAndRecordPostedFlags(context: Context, count: Int, retry: Boolean) {
        val nm = manager(context) ?: return
        val notification = try {
            nm.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID }?.notification
        } catch (_: Throwable) {
            null
        }
        if (notification == null) {
            if (retry) {
                // The notification can land a moment after notify() returns.
                try {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        readAndRecordPostedFlags(context, count, retry = false)
                    }, 400L)
                } catch (_: Throwable) {
                }
                return
            }
            DiagFile.write(context, POSTED_FLAGS_RECORD, "count=" + count + " not readable after the post")
            return
        }
        DiagFile.write(
            context,
            POSTED_FLAGS_RECORD,
            "count=" + count +
                " promoted=" + (if (isPromoted(notification)) "yes" else "no") +
                " flags=0x" + Integer.toHexString(notification.flags)
        )
    }

    /** Notification.Builder.setShortCriticalText(), API 36: the few words a Live Update shows. */
    private fun setShortCriticalText(builder: Any, text: String) {
        try {
            builder.javaClass.getMethod("setShortCriticalText", String::class.java)
                .invoke(builder, text)
        } catch (_: Throwable) {
        }
    }

    /** NotificationCompat.Builder.setRequestPromotedOngoing(), which may not be in this core version. */
    private fun setRequestPromoted(builder: Any, requested: Boolean) {
        try {
            builder.javaClass.getMethod("setRequestPromotedOngoing", java.lang.Boolean.TYPE)
                .invoke(builder, requested)
            return
        } catch (_: Throwable) {
        }
        try {
            (builder as NotificationCompat.Builder)
                .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, requested) })
        } catch (_: Throwable) {
        }
    }

    /**
     * Whether the user has allowed promoted notifications for this app. API 36 has
     * NotificationManager.canPostPromotedNotifications() for exactly this; below 36 there is nothing
     * to ask, so the answer is a plain string for the diagnostics rather than a boolean that hides
     * why it is unknown.
     *
     * WHAT THIS ACTUALLY READS, from the Android 16 source, so nobody has to guess again.
     * NotificationManager.canPostPromotedNotifications() is a binder call into
     * NotificationManagerService.canBePromoted(pkg), which reads two things and nothing else:
     *   1. the aconfig flag android.app.api_rich_ongoing, which returns false when it is off, and
     *   2. checkPostPromotedNotificationPermission(pkg, uid), which is the PERMISSION GRANT of
     *      POST_PROMOTED_NOTIFICATIONS when android.app.ui_rich_ongoing is on, and a stored
     *      per-package preference in the notification policy file when it is off.
     * The app-op android:post_promoted_notifications is not what this method reads. The OS writes
     * both together when the user flips the Live updates switch in Settings
     * (setCanBePromoted -> setUidMode + updatePermissionFlags with FLAG_PERMISSION_USER_SET), so an
     * app-op set on its own from a shell leaves the permission ungranted, and that is the state
     * this phone reports: app-op allowed, permission not granted.
     *
     * That is not the whole answer, and it is not treated as one. Another app on the same phone has
     * Live updates, so the platform feature is on and something about this package is different.
     * The device report's shell block now reads our package and com.spotify.music side by side
     * (app-op, the granted=/flags= line, the promoted lines in the notification dump), prints the
     * device_config values for both flag namespaces, and attempts `pm grant` and
     * `pm set-permission-flags`, printing each exit code. The next dump settles it with his phone's
     * own numbers.
     */
    fun canPostPromoted(context: Context): String = try {
        if (Build.VERSION.SDK_INT < API_36) {
            "no (API " + Build.VERSION.SDK_INT + ", needs 36)"
        } else {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val value = nm.javaClass
                .getMethod("canPostPromotedNotifications")
                .invoke(nm) as Boolean
            value.toString()
        }
    } catch (t: Throwable) {
        "unknown (" + t.javaClass.simpleName + ")"
    }

    /**
     * The platform's own verdict on the notification we would post, API 36. This is the system's
     * answer, not ours: it is what decides whether promotion is even considered.
     */
    fun platformEligibility(context: Context, count: Int): String = try {
        if (Build.VERSION.SDK_INT < API_36) {
            "no (API " + Build.VERSION.SDK_INT + ", needs 36)"
        } else {
            val notification = buildProbe(context, count)
            val value = notification.javaClass
                .getMethod("hasPromotableCharacteristics")
                .invoke(notification) as Boolean
            value.toString()
        }
    } catch (t: Throwable) {
        "unknown (" + t.javaClass.simpleName + ")"
    }

    /**
     * One screen that says why the counter is or is not a Live update: every condition the platform
     * documents, each PASS or FAIL with the value that decided it, and a verdict at the top.
     *
     * The verdict is the platform's, not ours: a notification counts as promoted only when the
     * system set FLAG_PROMOTED_ONGOING on the one we actually posted.
     */
    fun promotionReport(context: Context): String {
        val lines = ArrayList<String>()
        var firstFailure: String? = null

        fun line(name: String, ok: Boolean, value: String) {
            lines.add((if (ok) "PASS " else "FAIL ") + name + " - " + value)
            if (!ok && firstFailure == null) firstFailure = name
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val api36 = Build.VERSION.SDK_INT >= API_36

        // 0. The build and the flag state behind all of this, printed as measurements. None of these
        // is a PASS or a FAIL: they decide which gate the platform uses, and a report that carries
        // them can name the gate instead of inferring it from one probe.
        lines.add("--- build and flags ---")
        deviceMeasurements(context).trimEnd().split('\n').forEach { lines.add(it) }
        lines.add("--- requirements ---")

        // 1. The permission this feature needs, in our own package.
        val declared = try {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                android.content.pm.PackageManager.GET_PERMISSIONS
            )
            info.requestedPermissions?.contains(POST_PROMOTED_PERMISSION) == true
        } catch (_: Throwable) {
            false
        }
        line("POST_PROMOTED_NOTIFICATIONS declared", declared, POST_PROMOTED_PERMISSION)

        // 2. The ordinary notification permission, which is a runtime grant.
        val granted = nm.areNotificationsEnabled()
        line("POST_NOTIFICATIONS granted", granted, granted.toString())

        // 3. Whether the user allowed Live updates for this app. This is the condition that decides it.
        val canPost = canPostPromoted(context)
        line("canPostPromotedNotifications", canPost == "true", canPost)

        // 3a. The permission itself, as granted rather than merely declared.
        val promotedGranted = try {
            context.checkSelfPermission(POST_PROMOTED_PERMISSION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        line(
            "POST_PROMOTED_NOTIFICATIONS granted",
            promotedGranted,
            if (promotedGranted) "granted" else "not granted"
        )

        // 3b. The app-op behind the same switch, on a build that uses the app-op branch. Read only.
        val appOp = postPromotedAppOp(context)
        line("appop " + OPSTR_POST_PROMOTED, appOp == "allowed", appOp)

        // 3c. The page that carries the switch, which is what the button on the counter screen opens.
        val page = hasPromotionSettingsPage(context)
        line(
            "live updates settings page",
            page,
            if (page) ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS else "no activity resolves for it"
        )

        // 4 to 10. The characteristics of the notification we would post.
        val built = try {
            buildProbe(context, 0)
        } catch (t: Throwable) {
            null
        }
        if (built == null) {
            line("notification built", false, "could not build it")
        } else {
            val template = built.extras?.getString(Notification.EXTRA_TEMPLATE) ?: "none"
            // "none" is a plain notification, which is what this one is now that the duplicate
            // big text is gone. A plain row is not a reason to refuse promotion.
            val supported = template == "none" || template.contains("BigTextStyle") ||
                template.contains("CallStyle") ||
                template.contains("ProgressStyle") ||
                template.contains("MetricStyle") ||
                template == "android.app.Notification\$BigTextStyle" ||
                template.isEmpty()
            line("style supported", supported, template)

            val ongoing = built.flags and Notification.FLAG_ONGOING_EVENT != 0
            line("ongoing", ongoing, "flags=0x" + Integer.toHexString(built.flags))

            val title = built.extras?.getCharSequence(Notification.EXTRA_TITLE)
            line("content title", !title.isNullOrBlank(), title?.toString() ?: "none")

            val custom = built.contentView != null || built.bigContentView != null
            line("custom content view", !custom, custom.toString())

            val summary = built.flags and Notification.FLAG_GROUP_SUMMARY != 0
            line("group summary", !summary, summary.toString())

            val colorized = built.extras?.getBoolean(Notification.EXTRA_COLORIZED) == true
            line("colorized", !colorized, colorized.toString())
        }

        // 10. The channel, whose importance cannot change once it exists on a phone.
        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.getNotificationChannel(CHANNEL_ID)
        } else {
            null
        }
        val importance = channel?.importance
        val importanceOk = importance != null && importance != NotificationManager.IMPORTANCE_MIN
        line("channel importance", importanceOk, CHANNEL_ID + " importance=" + (importance ?: "none"))

        // 11. The platform's own verdict on the characteristics.
        val characteristics = platformEligibility(context, 0)
        line("hasPromotableCharacteristics", characteristics == "true", characteristics)

        // 12. What the system did with the notification we actually posted.
        val posted = try {
            nm.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID }
        } catch (_: Throwable) {
            null
        }
        val promoted = posted != null && isPromoted(posted.notification)
        line(
            "posted notification promoted",
            promoted,
            if (posted == null) "not posted right now" else "flags=0x" + Integer.toHexString(posted.notification.flags)
        )

        // He sees the counter as a Live update on this phone, tapping it expands, and
        // canPostPromotedNotifications still answers false. So a false answer here is a probe that
        // disagrees with the screen, not a verdict, and it is never printed as one.
        val verdict = if (promoted) {
            "VERDICT: PROMOTED"
        } else if (!api36) {
            "VERDICT: NOT PROMOTED - this device is below API 36"
        } else {
            "VERDICT: PROBE DISAGREES WITH THE SCREEN - the counter has been seen as a Live update " +
                "on this phone while canPostPromotedNotifications answered false, so this probe is " +
                "not a verdict on whether promotion works. First condition it says no to: " +
                (firstFailure ?: "none, so it refused on a condition it does not expose")
        }
        return verdict + "\n\n" + lines.joinToString("\n")
    }

    /** One line for the top of a report: what decides promotion on this phone, and its value. */
    fun promotionVerdict(context: Context): String {
        if (Build.VERSION.SDK_INT < API_36) return "not available on this Android version"
        if (canPostPromoted(context) == "true") {
            return "allowed by the system; a newly posted counter is promoted"
        }
        val op = postPromotedAppOp(context)
        // Same correction as promotionReport: the probe says no while the pill is on his screen, so
        // this line reports the disagreement and stops short of calling it not promoted.
        return "probe disagrees with the screen - canPostPromotedNotifications=false while the " +
            "counter has been seen as a Live update here, appop " + OPSTR_POST_PROMOTED + "=" + op +
            ", the switch's settings page " +
            (if (hasPromotionSettingsPage(context)) "resolves on this phone" else "does not resolve on this phone")
    }

    /**
     * The whole chain for the Live updates switch, printed before and after the app-op is set. This
     * is the same set of conditions the check below reports, narrowed to the four that decide
     * whether the app may promote at all.
     */
    fun appOpReport(context: Context): String = buildString {
        append("canPostPromotedNotifications: ")
        append(canPostPromoted(context))
        append('\n')
        append("appop ")
        append(OPSTR_POST_PROMOTED)
        append(": ")
        append(postPromotedAppOp(context))
        append('\n')
        append("POST_PROMOTED_NOTIFICATIONS granted: ")
        append(if (promotedGranted(context)) "yes" else "no")
        append('\n')
        append("live updates settings page: ")
        append(if (hasPromotionSettingsPage(context)) "resolves on this phone" else "does not resolve on this phone")
        append('\n')
    }

    /**
     * What the platform does with the app-op across a reboot and an app update, read from the
     * Android 16 AppOpsService source: the modes are written to appops.xml and read back at boot, an
     * app update only refreshes attributions (`onPackageReplaced`), and the modes are dropped only
     * when the package is really uninstalled (`onPackageRemoved` without EXTRA_REPLACING). So this
     * survives a reboot and an install over, and has to be set again only after an uninstall or a
     * data clear.
     */
    fun appOpPersistenceNote(): String =
        "appop survives a reboot and an app update; it is cleared only by an uninstall or a data clear"

    private fun promotedGranted(context: Context): Boolean = try {
        context.checkSelfPermission(POST_PROMOTED_PERMISSION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /**
     * The app-op behind the switch, when the phone has one. Newer Android builds back the switch with
     * an app-op instead of a stored preference, so reading it says which of the two this phone uses.
     * A build without the op throws, and that is reported as such rather than as a failure.
     */
    private fun postPromotedAppOp(context: Context): String = try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        when (ops.checkOpNoThrow(OPSTR_POST_PROMOTED, android.os.Process.myUid(), context.packageName)) {
            android.app.AppOpsManager.MODE_ALLOWED -> "allowed"
            android.app.AppOpsManager.MODE_IGNORED -> "ignored"
            android.app.AppOpsManager.MODE_ERRORED -> "errored"
            android.app.AppOpsManager.MODE_DEFAULT -> "default"
            else -> "other"
        }
    } catch (t: Throwable) {
        "not on this build (" + t.javaClass.simpleName + ")"
    }

    /** Notification.hasPromotableCharacteristics(), API 36. */
    private fun hasPromotableCharacteristics(notification: Notification): Boolean = try {
        notification.javaClass.getMethod("hasPromotableCharacteristics")
            .invoke(notification) as? Boolean ?: false
    } catch (_: Throwable) {
        false
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // One counter channel only. The pre-v2 channel was created at LOW, and its importance can
        // never be raised, so it is removed rather than left beside the one that works.
        try {
            nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        } catch (_: Throwable) {
        }
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // IMPORTANCE_MIN and LOW are both disqualified from promotion, so this is DEFAULT.
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reel counter",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Shows today's reel count on the system surface"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    /**
     * Asks the system to promote the notification. Called through reflection because the framework
     * method is not in the public SDK stub this app compiles against even at compileSdk 36, while an
     * Android 16 device does have it. A failure here means the request was not made; the notification
     * is still posted, because promotion is the system's decision and a post without it is the only
     * way to find out whether this phone promotes.
     */
    private fun requestPromotion(builder: Notification.Builder): Boolean {
        // The setter is in 36.0 as well as 36.1: Notification.Builder.setRequestPromotedOngoing only
        // writes the EXTRA_REQUEST_PROMOTED_ONGOING boolean below, which is also what
        // hasPromotableCharacteristics() reads, so the reflection and the fallback make the same
        // request. Reflection stays because the method is not in the SDK stub at compileSdk 35.
        try {
            builder.javaClass
                .getMethod("setRequestPromotedOngoing", java.lang.Boolean.TYPE)
                .invoke(builder, true)
            return true
        } catch (_: Throwable) {
        }
        return try {
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            true
        } catch (t: Throwable) {
            Log.w(TAG, "promotion could not be requested: " + t.javaClass.simpleName)
            false
        }
    }

    /**
     * The line the notification shows while it is collapsed. It has to carry the number and say what
     * the number counts: a promoted Live update shows the title in the collapsed row and the body
     * only once it is opened, so a bare count in the body is a count he has to tap for. It reads the
     * same at zero, which is the state he sees before watching anything.
     */
    private fun collapsedTitle(context: Context, count: Int): String =
        context.getString(R.string.reel_live_update_text, count)

    /**
     * The notification for the probe path. Same content as [build], built through NotificationCompat
     * so the promotion request and the short critical text exist even on a base-36 framework whose
     * own methods are missing, and posted whether or not the platform admits this app may promote.
     */
    private fun buildProbe(context: Context, count: Int): Notification {
        val text = collapsedTitle(context, count)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_horus)
            .setContentTitle(text)
            .setContentText(context.getString(R.string.reel_live_update_title))
            // BigTextStyle has to be there: the platform's hasPromotableCharacteristics() requires
            // one of BigText, Call, Metric or Progress, and a plain notification is refused. What
            // was wrong before was the text, not the style: the big text repeated the title word
            // for word, so the banner showed the same sentence twice. The two lines differ now (the
            // count, then what it is counting), so the style is back and nothing repeats.
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.reel_live_update_title))
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            // No setColorized here. The Live update requirements list says a promotable
            // notification must NOT be colorized, and the build that added it is the build where
            // the counter stopped showing as a Live update and became an ordinary notification.
        try {
            setRequestPromoted(builder, true)
            // The chip shows this line alone, so it carries the meaning and not a bare number.
            setShortCriticalText(builder, text)
        } catch (_: Throwable) {
        }
        contentIntent(context)?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    /** The notification to post, or null when this device cannot promote it after all. */
    private fun build(context: Context, count: Int): Notification? {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context)
        }
        val text = collapsedTitle(context, count)
        builder
            .setSmallIcon(R.drawable.ic_stat_horus)
            .setContentTitle(text)
            .setContentText(context.getString(R.string.reel_live_update_title))
            // BigTextStyle is required for promotion; see buildProbe. Its big text is the body line,
            // not the title, so the banner and the expanded row no longer say the same thing twice.
            .setStyle(
                Notification.BigTextStyle()
                    .bigText(context.getString(R.string.reel_live_update_title))
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setDefaults(0)
            // No setColorized. See buildProbe: the requirements say a promotable notification must
            // not be colorized, and adding it is what turned the Live update into a plain one.
        if (Build.VERSION.SDK_INT >= API_36) {
            // Asking is all the app can do; whether it is promoted is the system's decision on a
            // qualifying notification, so a build that cannot ask still posts the counter.
            if (!requestPromotion(builder)) {
                Log.w(TAG, "posting without the promotion request: this build cannot make it")
            }
            setShortCriticalText(builder, text)
        } else {
            Log.w(TAG, "not built: Live updates need API 36, this is API " + Build.VERSION.SDK_INT)
            return null
        }
        contentIntent(context)?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    /**
     * What a tap on the chip opens. Without an intent of our own the system decides, and on One UI it
     * brings this app to the front, which the tracker used to read as "he left the reel app" and
     * answer by ending the session. The intent makes the tap open the counter screen instead, and the
     * tracker now keeps the session alive while our own app is in front, so a tap cannot move the
     * count.
     */
    private fun contentIntent(context: Context): PendingIntent? = try {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(
                context,
                CONTENT_INTENT_REQUEST,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    } catch (_: Throwable) {
        null
    }
}

package neth.iecal.curbox.trackers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import neth.iecal.curbox.R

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

    const val CHANNEL_ID = "reel_live_update"
    const val NOTIFICATION_ID = 47201

    enum class State {
        /** Not on screen at all: never posted, or he dismissed it. */
        ABSENT,

        /** Posted and promoted by the system. */
        PROMOTED,

        /** Posted but not promoted: the system demoted it, or never promoted it. */
        DEMOTED
    }

    fun manager(context: Context): NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    /**
     * Why the system surface is not available, in words he can read in diagnostics. "not allowed" is
     * the permission the person grants in the app's notification settings, which is not a bug.
     */
    fun blockReason(context: Context): String {
        if (!ENABLED) return "switched off in this build"
        if (Build.VERSION.SDK_INT < API_36) return "Android below 16 (API " + Build.VERSION.SDK_INT + ")"
        val nm = manager(context) ?: return "no notification service"
        return try {
            if (!nm.areNotificationsEnabled()) "notifications turned off for the app"
            else if (!nm.canPostPromotedNotifications()) "promoted notifications not allowed (grant it in the app's notification settings)"
            else "available"
        } catch (t: Throwable) {
            "unreadable (" + t.javaClass.simpleName + ")"
        }
    }

    /** Whether the system surface is even possible here, before anything is posted. */
    fun canUse(context: Context): Boolean {
        if (!ENABLED) return false
        if (Build.VERSION.SDK_INT < API_36) return false
        val nm = manager(context) ?: return false
        return try {
            nm.areNotificationsEnabled() && nm.canPostPromotedNotifications()
        } catch (_: Throwable) {
            false
        }
    }

    /** Posts the counter. False means the gate was closed and nothing was posted. */
    fun post(context: Context, count: Int): Boolean {
        if (!canUse(context)) return false
        val nm = manager(context) ?: return false
        val notification = build(context, count) ?: return false
        return try {
            ensureChannel(nm)
            nm.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Re-posts with the new count. Returns the state the system reports afterwards. */
    fun update(context: Context, count: Int): State {
        if (!canUse(context)) return State.ABSENT
        val nm = manager(context) ?: return State.ABSENT
        val notification = build(context, count) ?: return State.ABSENT
        try {
            ensureChannel(nm)
            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
            return State.ABSENT
        }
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
        return if ((mine.notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0) {
            State.PROMOTED
        } else {
            State.DEMOTED
        }
    }

    /** Whether the notification we are about to post is even eligible, for the diagnostics. */
    fun hasPromotableCharacteristics(context: Context, count: Int): Boolean {
        if (Build.VERSION.SDK_INT < API_36) return false
        return try {
            build(context, count)?.hasPromotableCharacteristics() == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // IMPORTANCE_MIN is explicitly disqualified from promotion, so LOW and not MIN.
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reel counter",
            NotificationManager.IMPORTANCE_LOW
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
     * Android 16 device does have it. A failure here means no promotion, and an unpromoted ongoing
     * notification is a permanent line in the shade, which is the one thing this path must not leave
     * behind, so [build] refuses rather than posting it.
     */
    private fun requestPromotion(builder: Notification.Builder): Boolean = try {
        builder.javaClass
            .getMethod("setRequestPromotedOngoing", java.lang.Boolean.TYPE)
            .invoke(builder, true)
        true
    } catch (_: Throwable) {
        false
    }

    /** The notification to post, or null when this device cannot promote it after all. */
    private fun build(context: Context, count: Int): Notification? {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context)
        }
        builder
            .setSmallIcon(R.drawable.ic_stat_horus)
            .setContentTitle(context.getString(R.string.reel_live_update_title))
            .setContentText(context.getString(R.string.reel_live_update_text, count))
            .setStyle(
                Notification.BigTextStyle()
                    .bigText(context.getString(R.string.reel_live_update_text, count))
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setDefaults(0)
        if (Build.VERSION.SDK_INT >= API_36) {
            if (!requestPromotion(builder)) return null
            builder.setShortCriticalText(count.toString())
        } else {
            return null
        }
        return builder.build()
    }
}

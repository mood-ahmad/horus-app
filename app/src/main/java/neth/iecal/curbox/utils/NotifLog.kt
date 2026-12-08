package neth.iecal.curbox.utils

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One choke point for every notification Horus itself posts, updates or cancels.
 *
 * Why it exists: an icon was seen appearing in the status bar for an instant and vanishing again,
 * and nothing on the counter path posts a notification, so the app has to be able to say what it
 * did and when. Every call goes through here, so a notification cannot leave the app without
 * leaving a line behind, and the lines live in their own store that the Notification log screen
 * reads. It is deliberately not the general event log: that one is shared with the remote-control
 * work and its buffer belongs to it.
 *
 * Nothing here may throw or change behaviour. A failed write is swallowed and the notification is
 * still posted or cancelled exactly as before.
 */
object NotifLog {

    private const val PREFS = "horus_notification_log"
    private const val KEY = "lines"
    private const val MAX_LINES = 400
    private const val MAX_TEXT = 140

    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** Posts through the log: the line is written first, then the notification goes out. */
    fun post(
        context: Context?,
        manager: NotificationManager,
        id: Int,
        notification: Notification,
        site: String,
        tag: String? = null
    ) {
        line(context, "post", site, id, tag, notification, manager)
        try {
            if (tag != null) manager.notify(tag, id, notification) else manager.notify(id, notification)
        } catch (_: Throwable) {
        }
    }

    /** Cancels through the log, so a cancel is as visible as a post. */
    fun cancel(
        context: Context?,
        manager: NotificationManager,
        id: Int,
        site: String,
        tag: String? = null
    ) {
        line(context, "cancel", site, id, tag, null, manager)
        try {
            if (tag != null) manager.cancel(tag, id) else manager.cancel(id)
        } catch (_: Throwable) {
        }
    }

    /**
     * Logged just before a service hands its notification to startForeground. That call cannot be
     * wrapped (it belongs to Service), so the site logs and then calls it.
     */
    fun foreground(
        context: Context?,
        manager: NotificationManager,
        id: Int,
        notification: Notification,
        site: String
    ) {
        line(context, "foreground", site, id, null, notification, manager)
    }

    /** A trace line that is not a notification: the counter, a service connect, anything to line up. */
    fun note(context: Context?, site: String, detail: String) {
        append(context, stamp.format(Date()) + "  note        id=- tag=- ch=- imp=- site=" + site + " " + detail)
    }

    /** Newest first, one entry per line, ready to show on the screen. */
    fun lines(context: Context?): List<String> = read(context).asReversed()

    fun clear(context: Context?) {
        val ctx = context?.applicationContext ?: return
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "").apply()
        } catch (_: Throwable) {
        }
    }

    private fun line(
        context: Context?,
        action: String,
        site: String,
        id: Int,
        tag: String?,
        notification: Notification?,
        manager: NotificationManager?
    ) {
        val channel = notification?.channelId ?: "-"
        val importance = try {
            manager?.getNotificationChannel(channel)?.importance?.toString() ?: "-"
        } catch (_: Throwable) {
            "-"
        }
        val title = notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val entry = StringBuilder()
        entry.append(stamp.format(Date())).append("  ").append(action.padEnd(10))
        entry.append(" id=").append(id)
        entry.append(" tag=").append(tag ?: "-")
        entry.append(" ch=").append(channel)
        entry.append(" imp=").append(importance)
        entry.append(" site=").append(site)
        if (title.isNotEmpty()) entry.append(" title=").append(clip(title))
        if (text.isNotEmpty()) entry.append(" text=").append(clip(text))
        append(context, entry.toString())
    }

    private fun clip(value: String): String {
        val one = value.replace('\n', ' ').trim()
        return if (one.length <= MAX_TEXT) one else one.substring(0, MAX_TEXT) + "..."
    }

    private fun read(context: Context?): MutableList<String> {
        val ctx = context?.applicationContext ?: return mutableListOf()
        val raw = try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        } catch (_: Throwable) {
            ""
        }
        return raw.split("\n").filter { it.isNotBlank() }.toMutableList()
    }

    private fun append(context: Context?, entry: String) {
        val ctx = context?.applicationContext ?: return
        try {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val list = read(ctx)
            list.add(entry.replace('\n', ' '))
            while (list.size > MAX_LINES) list.removeAt(0)
            prefs.edit().putString(KEY, list.joinToString("\n")).apply()
        } catch (_: Throwable) {
        }
    }
}

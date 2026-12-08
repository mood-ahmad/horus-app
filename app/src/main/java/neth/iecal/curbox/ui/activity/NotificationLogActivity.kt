package neth.iecal.curbox.ui.activity

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import neth.iecal.curbox.R
import neth.iecal.curbox.utils.NotifLog

/**
 * The notification log, on a screen of its own.
 *
 * Separate from the general event log on purpose: this one only ever holds notifications, so a
 * flash in the status bar can be matched against the lines here without reading anything else.
 * Newest first, and the Clear button empties it so a fresh look starts clean.
 */
class NotificationLogActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_log)
        title = getString(R.string.notif_log_title)
        findViewById<Button>(R.id.notif_log_refresh).setOnClickListener { show() }
        findViewById<Button>(R.id.notif_log_clear).setOnClickListener {
            NotifLog.clear(this)
            show()
        }
        show()
    }

    private fun show() {
        val body = findViewById<TextView>(R.id.notif_log_body)
        val entries = NotifLog.lines(this)
        body.text = if (entries.isEmpty()) getString(R.string.notif_log_empty) else entries.joinToString("\n")
    }
}

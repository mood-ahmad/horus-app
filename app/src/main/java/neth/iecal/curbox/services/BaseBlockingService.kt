package neth.iecal.curbox.services

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.utils.ServiceProtectionManager
import kotlin.lazy

@SuppressLint("AccessibilityPolicy")
open class BaseBlockingService : AccessibilityService() {

    val dataStoreManager  by lazy {
        DataStoreManager(this)
    }

    private val protectionScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var lastHeartbeatMs = 0L

    /** Whether this connection has already put its notification in the foreground. */
    private var foregroundPosted = false

    var lastBackPressTimeStamp: Long =
        SystemClock.uptimeMillis() // prevents repetitive global actions

    override fun onServiceConnected() {
        super.onServiceConnected()
        startForegroundService()
        protectionScope.launch { setupProtectionOnConnect() }
    }

    private suspend fun setupProtectionOnConnect() {
        try {
            val config = dataStoreManager.settings.first().serviceProtectionConfig
            if (config.isEnabled) {
                ServiceWatchdogJob.schedule(this)
                ServiceProtectionManager.reinforceBackgroundExecution(this)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Writes the service's "alive" stamp and keeps the background execution exemptions fresh.
     * Throttled so it runs at most twice a minute.
     */
    private fun maybeHeartbeat() {
        val now = SystemClock.uptimeMillis()
        if (now - lastHeartbeatMs < 30_000L) return
        lastHeartbeatMs = now
        protectionScope.launch { runHeartbeat() }
    }

    private suspend fun runHeartbeat() {
        // Lands settings changes whose delay has run out, even when the UI is never opened
        try {
            dataStoreManager.applyDuePendingChanges()
        } catch (_: Exception) {
        }
        try {
            val config = dataStoreManager.settings.first().serviceProtectionConfig
            if (!config.isEnabled) return

            val nowMs = System.currentTimeMillis()
            dataStoreManager.updateServiceProtectionConfig {
                it.copy(appBlockerLastAliveMs = nowMs)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Puts the ongoing notification in the foreground, once per connection.
     *
     * Three things used to happen on every connect that are gone now. The channel was created
     * unconditionally, which is a metadata rewrite on an id that already exists and never the cause
     * of a missing icon; it is created only when it is absent. The notification was rebuilt and
     * re-posted every time, so a second connect cancelled and re-added the same icon; one fixed id
     * and one build mean a connect that finds it posted updates it in place, and this returns before
     * touching it at all. Nothing here calls cancel() or notify().
     *
     * What this cannot do is keep the icon up while the system destroys this service: a foreground
     * notification belongs to the service that posted it and goes with it. That is the reconnect
     * itself, and the count is made to survive it on the other side (see ReelsCountTracker).
     */
    private fun startForegroundService() {
        if (foregroundPosted) return
        neth.iecal.curbox.utils.NotifLog.note(this, "service", "startForeground from a fresh service connection")

        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.blocking_service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.blocking_service_channel_description)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val className = this::class.simpleName
        // No large icon on purpose. The bitmap that used to fill it was drawn from
        // R.drawable.logo, which is the old MOOD AHMAD shield and not the Horus mark,
        // so the shade showed a crest that belongs to nothing this app is. The small
        // icon is the Horus eye and is the only image the notification needs.
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.blocking_service_notification_title, className))
            .setContentText(getString(R.string.blocking_service_notification_text))
            .setSmallIcon(R.drawable.ic_stat_horus)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

        neth.iecal.curbox.utils.NotifLog.foreground(this, notificationManager, FOREGROUND_NOTIFICATION_ID, notification, "BaseBlockingService.startForeground")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }
        foregroundPosted = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        maybeHeartbeat()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            protectionScope.cancel()
        } catch (_: Exception) {
        }
    }

    override fun onInterrupt() {
    }


    fun isDelayOver( delay: Int): Boolean {
        val currentTime = SystemClock.uptimeMillis().toFloat()
        return currentTime - lastBackPressTimeStamp > delay
    }

    fun pressHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        lastBackPressTimeStamp = SystemClock.uptimeMillis()
    }

    fun pressBack() {
            performGlobalAction(GLOBAL_ACTION_BACK)
            lastBackPressTimeStamp = SystemClock.uptimeMillis()

    }

    companion object {
        /**
         * One channel for the blocking service. It is created when it is missing and never deleted:
         * deleting a channel cancels every notification on it, which is an icon that vanishes.
         */
        const val CHANNEL_ID = "blocking_service_channel"

        /**
         * One id for every blocking service, so a reconnect updates the notification that is
         * already there instead of posting a second one under a class-name hash.
         */
        const val FOREGROUND_NOTIFICATION_ID = 1101
    }
}
